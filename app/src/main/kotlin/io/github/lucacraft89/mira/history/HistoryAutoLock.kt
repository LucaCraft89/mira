// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.lucacraft89.mira.core.data.HistoryStore

/**
 * Locks the history ("until background", SPEC section 4) when the app leaves the foreground or the screen turns off.
 *
 * Install once from the host activity, after the store exists:
 * ```
 * class MainActivity : FragmentActivity() {
 *     override fun onCreate(savedInstanceState: Bundle?) {
 *         super.onCreate(savedInstanceState)
 *         HistoryAutoLock(historyStore).install(this)
 *         ...
 *     }
 * }
 * ```
 * It observes the activity lifecycle (ON_STOP, skipped for configuration changes) and `ACTION_SCREEN_OFF`, and
 * removes both when the activity is destroyed. Calling [install] twice for the same activity is harmless.
 */
class HistoryAutoLock(private val store: HistoryStore) {
    private var installedOn: ComponentActivity? = null

    fun install(activity: ComponentActivity) {
        if (installedOn === activity) return
        installedOn = activity

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) store.lock()
            }
        }
        ContextCompat.registerReceiver(
            activity, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (AutoLockPolicy.shouldLockOnStop(activity.isChangingConfigurations)) store.lock()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                runCatching { activity.unregisterReceiver(receiver) }
                if (installedOn === activity) installedOn = null
            }
        })
    }
}
