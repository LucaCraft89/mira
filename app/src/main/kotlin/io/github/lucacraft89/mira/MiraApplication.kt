package io.github.lucacraft89.mira

import android.app.Application

class MiraApplication : Application() {
    /** Manual dependency container (no DI framework by design). */
    val container: AppContainer by lazy { AppContainer(this) }
}
