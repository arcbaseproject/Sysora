package com.sysora.app.features

import com.sysora.app.features.applications.AppFilter
import com.sysora.app.features.applications.AppInfo
import com.sysora.app.features.applications.AppSort
import com.sysora.app.features.applications.AppsViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

class AppFilterTest {
    private fun app(pkg: String, system: Boolean, enabled: Boolean = true, installed: Boolean = true) =
        AppInfo(pkg, pkg, null, 1, system, enabled, installed, 10_000, 34, 0, 0, 0)

    private val apps = listOf(app("user.app", false), app("sys.app", true), app("sys.off", true, enabled = false), app("sys.gone", true, installed = false))
    private fun shown(f: AppFilter) = AppsViewModel.filter(apps, "", f, AppSort.NAME).map { it.pkg }

    @Test fun removedAppsOnlyAppearUnderRemoved() {
        assertEquals(listOf("user.app", "sys.app", "sys.off"), shown(AppFilter.ALL))
        assertEquals(listOf("sys.app", "sys.off"), shown(AppFilter.SYSTEM))
        assertEquals(listOf("sys.off"), shown(AppFilter.DISABLED))
        assertEquals(listOf("sys.gone"), shown(AppFilter.REMOVED))
    }
}
