package com.sysora.app.core.optimization

import android.os.Build
import com.sysora.app.core.database.ProfileDao
import com.sysora.app.core.database.ProfileEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

data class ProfileEntry(val key: String, val value: String)

data class Profile(
    val id: String,
    val name: String,
    val description: String,
    val builtIn: Boolean,
    val entries: List<ProfileEntry>,
    val dbId: Long? = null,
)

/** Built-in profiles are generated from this device's tunables; custom profiles are stored in Room. */
class ProfileManager(private val dao: ProfileDao) {

    val custom: Flow<List<Profile>> = dao.observe().map { list -> list.map { it.toProfile() } }

    fun builtIns(tunables: List<Tunable>, originals: Map<String, String>): List<Profile> {
        fun byRole(r: Role) = tunables.filter { it.role == r }
        fun options(t: Tunable) = (t.constraint as? Constraint.Choice)?.options?.mapNotNull { it.toLongOrNull() }?.sorted().orEmpty()
        fun highest(t: Tunable) = options(t).lastOrNull()
        fun highestAtMost(t: Tunable, fraction: Double) = options(t).let { o -> o.lastOrNull { it <= (o.last() * fraction) } ?: o.firstOrNull() }
        fun lowestAtLeast(t: Tunable, fraction: Double) = options(t).let { o -> o.firstOrNull { it >= (o.last() * fraction) } }
        fun entries(vararg groups: List<ProfileEntry>) = groups.toList().flatten()
        fun e(list: List<Tunable>, value: (Tunable) -> Any?) = list.mapNotNull { t -> value(t)?.let { ProfileEntry(t.key, it.toString()) } }

        val tunableKeys = tunables.map { it.key }.toSet()
        val maxFreqs = e(byRole(Role.CPU_MAX)) { highest(it) } + e(byRole(Role.GPU_MAX)) { highest(it) }
        return listOf(
            Profile("balanced", "Balanced", "Returns every parameter Sysora changed to the value it had before. Your device's own tuning.", true,
                originals.filterKeys { it in tunableKeys }.map { ProfileEntry(it.key, it.value) }),
            Profile("performance", "Performance", "Removes any lowered CPU and GPU frequency caps and shortens Android animations. Minimum frequencies are left alone, so idle power is unchanged.", true,
                entries(maxFreqs, e(byRole(Role.ANIMATION)) { "0.5" }, e(byRole(Role.POWER_SAVE)) { "0" })),
            Profile("battery", "Battery Saver", "Caps CPU and GPU clocks near 70% of their maximum and turns on Android Battery Saver. Peak speed drops; light use is mostly unaffected.", true,
                entries(e(byRole(Role.CPU_MAX)) { highestAtMost(it, 0.7) }, e(byRole(Role.GPU_MAX)) { highestAtMost(it, 0.7) }, e(byRole(Role.POWER_SAVE)) { "1" })),
            Profile("gaming", "Gaming", "Performance, plus a GPU minimum near half its maximum to avoid clock ramp-up stalls. Expect more heat; the device's thermal limits still apply.", true,
                entries(maxFreqs, e(byRole(Role.GPU_MIN)) { lowestAtLeast(it, 0.5) }, e(byRole(Role.ANIMATION)) { "0.5" }, e(byRole(Role.POWER_SAVE)) { "0" })),
        )
    }

    /** Resolves profile entries against this device's catalog. Unknown entries are kept and marked unsupported. */
    fun toChanges(profile: Profile, tunables: List<Tunable>): List<Change> {
        val byKey = tunables.associateBy { it.key }
        return profile.entries.mapNotNull { e ->
            val t = byKey[e.key]
            val target = t?.target ?: Target.parse(e.key) ?: return@mapNotNull null
            Change(target, e.value, t?.let { "${it.group?.let { g -> "$g · " } ?: ""}${it.title}" } ?: e.key, t?.constraint, t,
                unsupportedReason = if (t == null) "Not supported on this device." else null)
        }
    }

    suspend fun save(name: String, entries: List<ProfileEntry>, id: Long? = null): Long =
        dao.upsert(ProfileEntity(id ?: 0, name.trim().ifBlank { "Custom" }, encodeEntries(entries), System.currentTimeMillis()))

    suspend fun delete(id: Long) = dao.delete(id)

    fun export(profile: Profile): String = JSONObject()
        .put("format", FORMAT).put("version", 1).put("name", profile.name)
        .put("device", Build.MODEL ?: "unknown").put("createdAt", System.currentTimeMillis())
        .put("entries", JSONArray(encodeEntries(profile.entries)))
        .toString(2)

    /** Parses an exported profile. Throws [IllegalArgumentException] with a readable message on bad input. */
    fun parse(json: String): Pair<String, List<ProfileEntry>> {
        val o = runCatching { JSONObject(json) }.getOrElse { throw IllegalArgumentException("Not a JSON file.") }
        require(o.optString("format") == FORMAT) { "Not a Sysora profile." }
        require(o.optInt("version") == 1) { "Unsupported profile version." }
        val entries = decodeEntries(o.getJSONArray("entries").toString())
        require(entries.isNotEmpty()) { "The profile has no entries." }
        entries.forEach { e ->
            val t = Target.parse(e.key)
            require(t is Target.SysFile || t is Target.GlobalSetting || t == Target.PowerSave) { "Unsupported entry: ${e.key}" }
            require(OperationValidator.validateTarget(t!!) == null) { "Blocked entry: ${e.key}" }
            require(Regex("^[A-Za-z0-9_.\\-]{1,64}$").matches(e.value)) { "Invalid value for ${e.key}" }
        }
        return o.optString("name", "Imported").take(60) to entries
    }

    private fun ProfileEntity.toProfile() = Profile("custom:$id", name, "Custom profile", false, decodeEntries(entries), id)

    companion object {
        const val FORMAT = "sysora-profile"

        fun encodeEntries(entries: List<ProfileEntry>): String =
            JSONArray(entries.map { JSONObject().put("key", it.key).put("value", it.value) }).toString()

        fun decodeEntries(json: String): List<ProfileEntry> = runCatching {
            val a = JSONArray(json)
            (0 until a.length()).map { a.getJSONObject(it).let { o -> ProfileEntry(o.getString("key"), o.getString("value")) } }
        }.getOrDefault(emptyList())
    }
}
