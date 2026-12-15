package com.sysora.app.core.optimization

import com.sysora.app.core.database.OperationDao
import com.sysora.app.core.database.OperationEntity
import com.sysora.app.core.privileges.BackendSelector
import com.sysora.app.core.privileges.Capability
import com.sysora.app.core.privileges.ExecutionBackend
import com.sysora.app.core.privileges.ShellResult
import com.sysora.app.core.privileges.PrivilegeException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Every system change goes through here:
 * privileges → availability → original value → validation → backup → (user confirms the [Plan]) → write → verify → record,
 * with rollback of the whole batch if any step fails.
 */
class OptimizationEngine(
    private val access: TargetAccess,
    private val backend: (Capability) -> ExecutionBackend?,
    private val backups: BackupManager,
    private val history: OperationDao,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Returns a reason when a target must never be changed (essential packages). Not applied to restore/rollback. */
    private val protection: (Target) -> String? = { null },
) {
    private val mutex = Mutex()

    /** Steps 1–5: builds a plan the UI shows for confirmation. Nothing is written. */
    suspend fun preview(kind: OpKind, title: String, changes: List<Change>): Plan {
        val planned = changes.associate { (it.target as? Target.SysFile)?.path to it.value }
        val items = changes.map { c ->
            val error = c.unsupportedReason
                ?: OperationValidator.validateTarget(c.target)
                ?: (if (kind == OpKind.RESTORE || kind == OpKind.ROLLBACK) null else protection(c.target))
                ?: if (backend(c.target.capability) == null) BackendSelector.missingMessage(c.target.capability) else null
            if (error != null) return@map PlanItem(c, null, error)
            val current = access.read(c.target) ?: return@map PlanItem(c, null, "Not available on this device.")
            val err = OperationValidator.validateValue(c.value, c.constraint, kind) ?: relationError(c, planned)
            PlanItem(c, current, err)
        }
        return Plan(kind, title, items.sortedBy { relaxOrder(it) })
    }

    /** Steps 6–11 for every applicable item of a confirmed plan. */
    suspend fun apply(plan: Plan): ApplyResult = mutex.withLock {
        // A half-applied batch must always finish or roll back, even if the caller's scope is cancelled.
        withContext(NonCancellable) { applyLocked(plan) }
    }

    private suspend fun applyLocked(plan: Plan): ApplyResult {
        val batch = UUID.randomUUID().toString()
        val done = ArrayList<Pair<PlanItem, String>>()
        val skipped = plan.items.count { it.unchanged }
        for (item in plan.applicable) {
            val c = item.change
            val failure = try {
                val before = access.read(c.target) ?: throw StepFailure("${c.label}: no longer available.")
                if (plan.kind != OpKind.RESTORE) backups.saveIfAbsent(c.target.key, c.label, before)
                done += item to before
                val r = access.write(c.target, c.value)
                if (!r.ok) throw StepFailure("${c.label}: ${r.message}")
                val after = access.read(c.target)
                if (after == null || !sameValue(after, c.value)) throw StepFailure("${c.label}: wrote ${c.value} but the system reports ${after ?: "nothing"}.")
                record(batch, plan.kind, c, before, after, true, "Verified")
                null
            } catch (e: StepFailure) {
                e.message
            } catch (e: PrivilegeException) {
                "${c.label}: ${e.message}"
            } catch (e: Exception) {
                "${c.label}: ${e.message ?: e.javaClass.simpleName}"
            }
            if (failure != null) {
                bestEffortDatabaseUpdate { record(batch, plan.kind, c, item.current, null, false, failure) }
                val (ok, bad) = rollback(batch, done)
                return ApplyResult.Failure(failure, ok + bad, ok, bad)
            }
        }
        // Keep originals until every write and history insert has succeeded.
        for ((item, _) in done) {
            bestEffortDatabaseUpdate { backups.forgetIfMatches(item.change.target.key, item.change.value) }
        }
        return ApplyResult.Success(batch, done.size, skipped)
    }

    /**
     * One-shot operations that have no single "value" to restore, such as recompiling an app.
     * Still privilege-checked, serialized with other changes and recorded in history.
     */
    suspend fun runAction(label: String, key: String, capability: Capability, command: String, timeoutMs: Long = 15_000): ShellResult = mutex.withLock {
        val b = backend(capability) ?: return@withLock ShellResult(-1, "", BackendSelector.missingMessage(capability)).also {
            history.insert(OperationEntity(0, UUID.randomUUID().toString(), clock(), OpKind.PACKAGE.name, key, label, null, null, false, it.err))
        }
        val r = withContext(NonCancellable) { b.exec(command, timeoutMs) }
        history.insert(OperationEntity(0, UUID.randomUUID().toString(), clock(), OpKind.PACKAGE.name, key, label, null, null, r.ok, if (r.ok) "Completed" else r.message))
        r
    }

    /** Undoes an earlier successful batch by writing back the values recorded before it. */
    suspend fun undoBatchPlan(batchId: String): Plan {
        val ops = history.batch(batchId).filter { it.success && it.kind != OpKind.ROLLBACK.name && it.oldValue != null }
        val changes = ops.reversed().mapNotNull { op ->
            Target.parse(op.key)?.let { Change(it, op.oldValue!!, op.label, null) }
        }
        return preview(OpKind.ROLLBACK, "Undo changes", changes)
    }

    /** Plan that writes every stored original value back. */
    suspend fun restorePlan(keys: Set<String>? = null): Plan {
        val changes = backups.all().filter { keys == null || it.key in keys }.mapNotNull { o ->
            Target.parse(o.key)?.let { Change(it, o.value, o.label, null) }
        }
        return preview(OpKind.RESTORE, "Restore original values", changes)
    }

    private suspend fun rollback(batch: String, done: List<Pair<PlanItem, String>>): Pair<Int, Int> {
        var ok = 0; var bad = 0
        for ((item, before) in done.asReversed()) {
            val c = item.change
            // A rejected write may have done nothing, or the kernel may have clamped it.
            val current = runCatching { access.read(c.target) }.getOrNull()
            val unchanged = current != null && sameValue(current, before)
            val success = unchanged || runCatching {
                access.write(c.target, before).ok && access.read(c.target)?.let { sameValue(it, before) } == true
            }.getOrDefault(false)
            if (success) bestEffortDatabaseUpdate { backups.forgetIfMatches(c.target.key, before) }
            if (unchanged) continue
            // A broken history database must never block recovery of the remaining targets.
            bestEffortDatabaseUpdate {
                record(batch, OpKind.ROLLBACK, c, current ?: c.value, before, success, if (success) "Rolled back" else "Rollback failed")
            }
            if (success) ok++ else bad++
        }
        return ok to bad
    }

    private suspend fun relationError(c: Change, planned: Map<String?, String>): String? {
        val t = c.tunable ?: return null
        val v = c.value.toLongOrNull() ?: return null
        suspend fun sibling(path: String) = (planned[path] ?: access.read(Target.SysFile(path)))?.toLongOrNull()
        t.atMostPath?.let { p -> sibling(p)?.let { if (v > it) return "Must not exceed the paired maximum (${t.display(it.toString())})." } }
        t.atLeastPath?.let { p -> sibling(p)?.let { if (v < it) return "Must not be below the paired minimum (${t.display(it.toString())})." } }
        return null
    }

    /** Changes that loosen a min/max pair run first so the kernel never sees min > max mid-batch. */
    private fun relaxOrder(item: PlanItem): Int {
        val t = item.change.tunable
        // History and backups store paths without catalog metadata.
        val name = (item.change.target as? Target.SysFile)?.path?.substringAfterLast('/')
        val new = item.change.value.toLongOrNull() ?: return 1
        val cur = item.current?.toLongOrNull() ?: return 1
        return when {
            new >= cur && (t?.atLeastPath != null || name in maxFiles) -> 0 // raising a maximum
            new <= cur && (t?.atMostPath != null || name in minFiles) -> 0 // lowering a minimum
            else -> 1
        }
    }

    private inline fun bestEffortDatabaseUpdate(update: () -> Unit) {
        try {
            update()
        } catch (e: Exception) {
            java.util.logging.Logger.getLogger("OptimizationEngine")
                .log(java.util.logging.Level.WARNING, "Could not update operation history or backups", e)
        }
    }

    private suspend fun record(batch: String, kind: OpKind, c: Change, old: String?, new: String?, success: Boolean, message: String) {
        history.insert(OperationEntity(0, batch, clock(), kind.name, c.target.key, c.label, old, new ?: c.value, success, message))
    }

    private companion object {
        val maxFiles = setOf("scaling_max_freq", "max_freq", "gpu_max_clock", "dirty_ratio")
        val minFiles = setOf("scaling_min_freq", "min_freq", "gpu_min_clock", "dirty_background_ratio")
    }

    private class StepFailure(message: String) : Exception(message)
}
