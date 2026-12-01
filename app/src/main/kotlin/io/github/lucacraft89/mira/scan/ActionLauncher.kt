// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.PersistableBundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import androidx.browser.customtabs.CustomTabsIntent
import io.github.lucacraft89.mira.core.parser.Contact
import io.github.lucacraft89.mira.core.parser.Email
import io.github.lucacraft89.mira.core.parser.LinkSafety
import io.github.lucacraft89.mira.core.parser.Wifi
import io.github.lucacraft89.mira.core.parser.WifiAuth

/**
 * Executes dock actions. Decisions live in [ActionPlanner]; this class only builds intents.
 * Never uses `Intent.parseUri`, never launches a blocked scheme, and reports every failure via [onMessage].
 */
class ActionLauncher(
    private val context: Context,
    private val settings: SettingsReader,
    private val onMessage: (ScanMessage) -> Unit,
) {
    fun perform(model: DockUiModel) {
        when (val plan = ActionPlanner.plan(model, settings)) {
            is ActionPlan.ViewUrl -> viewUrl(plan)
            is ActionPlan.ViewUri -> viewUri(plan.uri, plan.noHandler)
            is ActionPlan.AddWifi -> addWifi(plan.wifi)
            is ActionPlan.CopyWifiPassword -> {
                if (plan.password.isNullOrEmpty()) onMessage(ScanMessage.NO_APP_FOR_ACTION)
                else {
                    copyToClipboard(plan.password, sensitive = true)
                    onMessage(plan.message)
                }
            }
            is ActionPlan.InsertContact -> start(contactIntent(plan.contact))
            is ActionPlan.InsertEvent -> start(eventIntent(plan))
            is ActionPlan.Dial -> start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", plan.number, null)))
            is ActionPlan.Message -> start(smsIntent(plan))
            is ActionPlan.Mail -> start(mailIntent(plan.email))
            is ActionPlan.PayShare -> share(plan.text)
            is ActionPlan.Copy -> copy(plan.text, plan.sensitive)
            ActionPlan.Blocked -> onMessage(ScanMessage.LINK_BLOCKED)
            ActionPlan.None -> Unit
        }
    }

    /** Secondary Copy button. */
    fun copy(text: String, sensitive: Boolean) {
        if (text.isEmpty()) return
        copyToClipboard(text, sensitive)
        // Android 13+ shows its own confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onMessage(ScanMessage.COPIED)
    }

    fun share(text: String) {
        if (text.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        start(Intent.createChooser(send, null))
    }

    /** `FIDO:/` hand-off: fire straight away, report failure with a snackbar. */
    fun openFido(text: String) {
        try {
            start(Intent(Intent.ACTION_VIEW, Uri.parse(text.trim())), report = false)
        } catch (e: ActivityNotFoundException) {
            onMessage(ScanMessage.NO_PASSKEY_HANDLER)
        } catch (e: SecurityException) {
            onMessage(ScanMessage.NO_PASSKEY_HANDLER)
        }
    }

    fun openAppSettings() {
        start(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    }

    // --- builders -----------------------------------------------------------------------------------------

    private fun viewUrl(plan: ActionPlan.ViewUrl) {
        // Defence in depth: a blocked scheme must never reach startActivity.
        if (LinkSafety.analyze(plan.url).isBlocked) {
            onMessage(ScanMessage.LINK_BLOCKED)
            return
        }
        val uri = Uri.parse(plan.url)
        if (plan.customTab) {
            try {
                CustomTabsIntent.Builder().build().launchUrl(context, uri)
                return
            } catch (e: ActivityNotFoundException) {
                // fall through to a plain VIEW, which reports its own failure
            }
        }
        start(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    }

    private fun viewUri(uri: String, noHandler: ScanMessage) {
        if (LinkSafety.analyze(uri).isBlocked) {
            onMessage(ScanMessage.LINK_BLOCKED)
            return
        }
        start(Intent(Intent.ACTION_VIEW, Uri.parse(uri)), noHandler)
    }

    private fun addWifi(w: Wifi) {
        val suggestion = try {
            val b = WifiNetworkSuggestion.Builder().setSsid(w.ssid).setIsHiddenSsid(w.hidden)
            val pass = w.password
            if (w.auth != WifiAuth.NONE && !pass.isNullOrEmpty()) {
                if (w.auth == WifiAuth.WPA3) b.setWpa3Passphrase(pass) else b.setWpa2Passphrase(pass)
            }
            b.build()
        } catch (e: IllegalArgumentException) {
            // e.g. passphrase outside 8..63 characters: the platform refuses it, so hand the password over instead.
            val fallback = w.password
            if (!fallback.isNullOrEmpty()) {
                copyToClipboard(fallback, sensitive = true)
                onMessage(ScanMessage.PASSWORD_COPIED)
            } else {
                onMessage(ScanMessage.WIFI_FAILED)
            }
            return
        }
        val intent = Intent(Settings.ACTION_WIFI_ADD_NETWORKS).apply {
            putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(suggestion))
        }
        start(intent, ScanMessage.WIFI_FAILED)
    }

    private fun contactIntent(c: Contact): Intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
        type = ContactsContract.Contacts.CONTENT_TYPE
        c.name?.let { putExtra(ContactsContract.Intents.Insert.NAME, it) }
        c.organization?.let { putExtra(ContactsContract.Intents.Insert.COMPANY, it) }
        c.title?.let { putExtra(ContactsContract.Intents.Insert.JOB_TITLE, it) }
        c.phones.getOrNull(0)?.let { putExtra(ContactsContract.Intents.Insert.PHONE, it) }
        c.phones.getOrNull(1)?.let { putExtra(ContactsContract.Intents.Insert.SECONDARY_PHONE, it) }
        c.phones.getOrNull(2)?.let { putExtra(ContactsContract.Intents.Insert.TERTIARY_PHONE, it) }
        c.emails.getOrNull(0)?.let { putExtra(ContactsContract.Intents.Insert.EMAIL, it) }
        c.emails.getOrNull(1)?.let { putExtra(ContactsContract.Intents.Insert.SECONDARY_EMAIL, it) }
        c.emails.getOrNull(2)?.let { putExtra(ContactsContract.Intents.Insert.TERTIARY_EMAIL, it) }
        c.addresses.firstOrNull()?.let { putExtra(ContactsContract.Intents.Insert.POSTAL, it) }
        val notes = listOfNotNull(c.note, c.urls.joinToString("\n").ifEmpty { null }).joinToString("\n")
        if (notes.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.NOTES, notes)
    }

    private fun eventIntent(e: ActionPlan.InsertEvent): Intent =
        Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
            e.title?.let { putExtra(CalendarContract.Events.TITLE, it) }
            e.location?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
            e.description?.let { putExtra(CalendarContract.Events.DESCRIPTION, it) }
            e.beginMs?.let { putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
            e.endMs?.let { putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
            if (e.allDay) putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
        }

    private fun smsIntent(m: ActionPlan.Message): Intent {
        val to = m.numbers.joinToString(";")
        return Intent(Intent.ACTION_SENDTO, Uri.fromParts("sms", to, null)).apply {
            m.body?.let { putExtra("sms_body", it) }
        }
    }

    private fun mailIntent(e: Email): Intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
        putExtra(Intent.EXTRA_EMAIL, e.to.toTypedArray())
        if (e.cc.isNotEmpty()) putExtra(Intent.EXTRA_CC, e.cc.toTypedArray())
        if (e.bcc.isNotEmpty()) putExtra(Intent.EXTRA_BCC, e.bcc.toTypedArray())
        e.subject?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
        e.body?.let { putExtra(Intent.EXTRA_TEXT, it) }
    }

    // --- plumbing -----------------------------------------------------------------------------------------

    /**
     * Starts [intent]. With [report] true failures become a snackbar message ([failure]); otherwise the
     * exception propagates so the caller can pick its own message.
     */
    private fun start(intent: Intent, failure: ScanMessage = ScanMessage.NO_APP_FOR_ACTION, report: Boolean = true) {
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!report) {
            context.startActivity(intent)
            return
        }
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            onMessage(failure)
        } catch (e: SecurityException) {
            onMessage(failure)
        }
    }

    private fun copyToClipboard(text: String, sensitive: Boolean) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText(null, text)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE
                    else "android.content.extra.IS_SENSITIVE",
                    true,
                )
            }
        }
        cm.setPrimaryClip(clip)
    }
}
