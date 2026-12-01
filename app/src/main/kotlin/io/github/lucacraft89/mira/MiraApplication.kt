// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira

import android.app.Application

class MiraApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
    }

    /** Manual dependency container (no DI framework by design). */
    val container: AppContainer by lazy { AppContainer(this) }
}
