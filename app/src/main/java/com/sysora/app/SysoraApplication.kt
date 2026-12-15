package com.sysora.app

import android.app.Application
import com.topjohnwu.superuser.Shell

class SysoraApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Must be configured before the first Shell is created. No shell is created until root is requested.
        Shell.enableVerboseLogging = BuildConfig.DEBUG
        Shell.setDefaultBuilder(Shell.Builder.create().setTimeout(15))
        container = AppContainer(this)
        container.privileges.start()
    }
}
