package com.sysora.app.core.optimization

import com.sysora.app.core.database.OriginalDao
import com.sysora.app.core.database.OriginalValueEntity

/** Keeps the value each target had before Sysora first touched it, until it is restored. */
class BackupManager(private val dao: OriginalDao, private val clock: () -> Long = System::currentTimeMillis) {
    val originals = dao.observe()

    suspend fun all() = dao.all()

    suspend fun saveIfAbsent(key: String, label: String, value: String) =
        dao.insertIfAbsent(OriginalValueEntity(key, label, value, clock()))

    /** Drops the backup once the target is back at its original value, so "active changes" stays accurate. */
    suspend fun forgetIfMatches(key: String, current: String, restored: Boolean) {
        val o = dao.get(key) ?: return
        if (restored || sameValue(o.value, current)) dao.delete(key)
    }
}
