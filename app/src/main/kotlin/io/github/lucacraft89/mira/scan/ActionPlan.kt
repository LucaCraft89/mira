// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.parser.CalendarEvent
import io.github.lucacraft89.mira.core.parser.Contact
import io.github.lucacraft89.mira.core.parser.Email
import io.github.lucacraft89.mira.core.parser.LinkSafety
import io.github.lucacraft89.mira.core.parser.Otp
import io.github.lucacraft89.mira.core.parser.Payment
import io.github.lucacraft89.mira.core.parser.Phone
import io.github.lucacraft89.mira.core.parser.Sms
import io.github.lucacraft89.mira.core.parser.Url
import io.github.lucacraft89.mira.core.parser.Wifi
import io.github.lucacraft89.mira.core.parser.WifiAuth
import io.github.lucacraft89.mira.core.parser.Geo
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * What a dock action should do, decided without touching Android APIs.
 * [ActionLauncher] turns a plan into an Intent. Keeping this pure makes the safety rules testable.
 */
sealed interface ActionPlan {
    /** http(s)/other URL. [customTab] only applies to http(s). */
    data class ViewUrl(val url: String, val customTab: Boolean) : ActionPlan

    /** Generic ACTION_VIEW of [uri]; [noHandler] is shown when nothing can handle it. */
    data class ViewUri(val uri: String, val noHandler: ScanMessage = ScanMessage.NO_APP_FOR_ACTION) : ActionPlan

    data class AddWifi(val wifi: Wifi) : ActionPlan

    /** WEP (unsupported by the platform API) or a Wi-Fi code without a usable password: copy it instead. */
    data class CopyWifiPassword(val password: String?, val message: ScanMessage) : ActionPlan

    data class InsertContact(val contact: Contact) : ActionPlan

    data class InsertEvent(
        val title: String?,
        val location: String?,
        val description: String?,
        val beginMs: Long?,
        val endMs: Long?,
        val allDay: Boolean,
    ) : ActionPlan

    data class Dial(val number: String) : ActionPlan
    data class Message(val numbers: List<String>, val body: String?) : ActionPlan
    data class Mail(val email: Email) : ActionPlan

    /** EPC payload has no URI form: offer it to any app via the share sheet. */
    data class PayShare(val text: String) : ActionPlan

    data class Copy(val text: String, val sensitive: Boolean) : ActionPlan

    /** Link scheme that must never be launched. */
    data object Blocked : ActionPlan

    data object None : ActionPlan
}

object ActionPlanner {
    fun plan(
        model: DockUiModel,
        settings: SettingsReader,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ActionPlan {
        if (!model.primaryEnabled) return if (model.isBlocked) ActionPlan.Blocked else ActionPlan.None
        val c = model.content
        return when (model.primary) {
            DockAction.OPEN_LINK -> planUrl((c as Url).url, settings)
            DockAction.CONNECT_WIFI -> {
                val w = c as Wifi
                if (w.auth == WifiAuth.WEP) ActionPlan.CopyWifiPassword(w.password, ScanMessage.WEP_PASSWORD_COPIED)
                else ActionPlan.AddWifi(w)
            }
            DockAction.COPY_PASSWORD -> {
                val w = c as Wifi
                ActionPlan.CopyWifiPassword(
                    w.password,
                    if (w.auth == WifiAuth.WEP) ScanMessage.WEP_PASSWORD_COPIED else ScanMessage.PASSWORD_COPIED,
                )
            }
            DockAction.ADD_CONTACT -> ActionPlan.InsertContact(c as Contact)
            DockAction.ADD_TO_CALENDAR -> planEvent(c as CalendarEvent, zone)
            DockAction.CALL -> ActionPlan.Dial((c as Phone).number)
            DockAction.MESSAGE -> (c as Sms).let { ActionPlan.Message(it.numbers, it.body) }
            DockAction.EMAIL -> ActionPlan.Mail(c as Email)
            DockAction.OPEN_MAP -> planViewUri((c as Geo).raw, ScanMessage.NO_APP_FOR_ACTION)
            DockAction.PAY -> when (c) {
                is Payment.Crypto -> planViewUri(c.raw, ScanMessage.NO_APP_FOR_ACTION)
                else -> ActionPlan.PayShare(c.raw)
            }
            DockAction.ADD_AUTHENTICATOR -> planViewUri((c as Otp).raw, ScanMessage.NO_AUTHENTICATOR)
            DockAction.COPY -> ActionPlan.Copy(model.copyText, model.sensitive)
        }
    }

    fun planUrl(url: String, settings: SettingsReader): ActionPlan {
        val a = LinkSafety.analyze(url)
        if (a.isBlocked) return ActionPlan.Blocked
        val full = if (a.scheme == null) "https://${a.url}" else a.url
        val web = a.scheme == null || a.scheme == "http" || a.scheme == "https"
        return ActionPlan.ViewUrl(full, customTab = web && settings.openLinksInCustomTab)
    }

    fun planViewUri(uri: String, noHandler: ScanMessage): ActionPlan =
        if (LinkSafety.analyze(uri).isBlocked) ActionPlan.Blocked else ActionPlan.ViewUri(uri.trim(), noHandler)

    fun planEvent(e: CalendarEvent, zone: ZoneId): ActionPlan.InsertEvent {
        val start = e.start
        val end = e.end
        val allDay = start?.allDay == true
        val begin: Long?
        var endMs: Long?
        if (start == null) {
            begin = null
            endMs = null
        } else if (allDay) {
            // The calendar app expects all-day times as UTC midnight; iCalendar DTEND is already exclusive.
            begin = start.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            endMs = end?.date?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
                ?: start.date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } else {
            begin = start.toInstant(zone).toEpochMilli()
            endMs = end?.toInstant(zone)?.toEpochMilli()
        }
        return ActionPlan.InsertEvent(
            title = e.summary,
            location = e.location,
            description = e.description,
            beginMs = begin,
            endMs = endMs,
            allDay = allDay,
        )
    }
}
