// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import io.github.lucacraft89.mira.integration.LaunchRequest
import io.github.lucacraft89.mira.history.HistoryAutoLock
import io.github.lucacraft89.mira.integration.LaunchRequestParser

/** FragmentActivity (a ComponentActivity) because BiometricPrompt needs one. */
class MainActivity : FragmentActivity() {
    private var launchRequest by mutableStateOf<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Lock the encrypted history when the app is stopped or the screen turns off.
        HistoryAutoLock((application as MiraApplication).container.historyStore).install(this)
        // Only the first creation handles the intent; a recreation must not replay a share.
        if (savedInstanceState == null) launchRequest = parse(intent)
        setContent {
            MiraApp(launchRequest = launchRequest, onLaunchHandled = { launchRequest = null })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parse(intent)?.let { launchRequest = it }
    }

    private fun parse(intent: Intent): LaunchRequest? {
        val stream: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        return LaunchRequestParser.parse(intent.action, intent.type, intent.getCharSequenceExtra(Intent.EXTRA_TEXT), stream)
    }
}
