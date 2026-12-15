package com.sysora.app.features.profiles

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.design.PlanRunner
import com.sysora.app.core.optimization.OpKind
import com.sysora.app.core.optimization.Profile
import com.sysora.app.core.optimization.ProfileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfilesViewModel(private val c: AppContainer) : ViewModel() {
    val runner = PlanRunner(c.engine, viewModelScope)
    val tunables = c.tunables
    val originals = c.backups.originals.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val profiles: StateFlow<List<Profile>> = combine(c.tunables, c.backups.originals, c.profiles.custom) { t, o, custom ->
        c.profiles.builtIns(t, o.associate { it.key to it.value }) + custom
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Opens the confirmation dialog with the device-resolved plan. Nothing is applied until the user confirms. */
    fun preview(p: Profile) = runner.preview(OpKind.PROFILE, "Apply ${p.name}", c.profiles.toChanges(p, c.tunables.value))

    fun restoreAll() = runner.previewWith { c.engine.restorePlan() }

    suspend fun currentValues(): Map<String, String?> = c.access.readAll(c.tunables.value.map { it.target })

    /** Saves every readable catalog value as a custom profile: a configuration backup that can be exported. */
    fun captureCurrent(name: String) = viewModelScope.launch {
        val values = currentValues()
        val entries = c.tunables.value.mapNotNull { t -> values[t.key]?.takeIf { it != "null" }?.let { ProfileEntry(t.key, it) } }
        c.profiles.save(name, entries)
        runner.notify("Saved ${entries.size} values as \"$name\".")
    }

    fun delete(p: Profile) = viewModelScope.launch { p.dbId?.let { c.profiles.delete(it) } }

    fun export(p: Profile, uri: Uri, resolver: ContentResolver) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching { resolver.openOutputStream(uri, "wt")!!.use { it.write(c.profiles.export(p).toByteArray()) } }.isSuccess }
        runner.notify(if (ok) "Exported ${p.name}." else "Failed: could not write the file.")
    }

    fun import(uri: Uri, resolver: ContentResolver) = viewModelScope.launch {
        val msg = withContext(Dispatchers.IO) {
            runCatching {
                val text = resolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                require(text.length < 512_000) { "File too large." }
                val (name, entries) = c.profiles.parse(text)
                c.profiles.save(name, entries)
                "Imported \"$name\" (${entries.size} entries). Unsupported entries are skipped when applying."
            }.getOrElse { "Failed: ${it.message}" }
        }
        runner.notify(msg)
    }

    suspend fun load(id: Long): Profile? = profiles.value.firstOrNull { it.dbId == id }

    fun save(id: Long?, name: String, entries: List<ProfileEntry>, done: () -> Unit) = viewModelScope.launch {
        c.profiles.save(name, entries, id); done()
    }
}
