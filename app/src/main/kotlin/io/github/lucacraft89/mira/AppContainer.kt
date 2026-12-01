// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira

import android.content.Context
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.data.createHistoryStore
import io.github.lucacraft89.mira.data.AppSettings
import io.github.lucacraft89.mira.data.HistoryRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings: AppSettings by lazy { AppSettings(appContext, appScope) }

    /** One per process: the store owns the unlocked key and the pending log. */
    val historyStore: HistoryStore by lazy { createHistoryStore(appContext) }

    /** Feeds scans and created codes into [historyStore]. */
    val recorder: HistoryRecorder by lazy { HistoryRecorder(historyStore, appScope) }
}
