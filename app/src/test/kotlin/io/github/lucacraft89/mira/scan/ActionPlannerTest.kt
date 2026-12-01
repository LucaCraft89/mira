// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.parser.CalendarEvent
import io.github.lucacraft89.mira.core.parser.Contact
import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.core.parser.Email
import io.github.lucacraft89.mira.core.parser.JvmSpoofDetector
import io.github.lucacraft89.mira.core.parser.Wifi
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Test

class ActionPlannerTest {
    private val utc = ZoneId.of("UTC")
    private val plain = InMemorySettings(openLinksInCustomTab = false)
    private val tabs = InMemorySettings(openLinksInCustomTab = true)

    private fun plan(text: String, settings: SettingsReader = plain, format: String = "QRCode", zone: ZoneId = utc): ActionPlan {
        val m = DockModels.build(ContentParser.parse(text, format), JvmSpoofDetector, zone, Locale.US)
        return ActionPlanner.plan(m, settings, zone)
    }

    // ---- links --------------------------------------------------------------------------------------

    @Test fun httpsUrlIsViewedByDefault() {
        assertEquals(ActionPlan.ViewUrl("https://example.com/a", customTab = false), plan("https://example.com/a"))
    }

    @Test fun customTabOnlyForWebSchemesWhenEnabled() {
        assertEquals(ActionPlan.ViewUrl("https://example.com/a", customTab = true), plan("https://example.com/a", tabs))
        assertEquals(ActionPlan.ViewUrl("http://example.com/", customTab = true), plan("http://example.com/", tabs))
        assertEquals(ActionPlan.ViewUrl("myapp://open", customTab = false), plan("myapp://open", tabs))
    }

    @Test fun blockedSchemesAreNeverLaunched() {
        for (u in listOf(
            "intent://x#Intent;scheme=a;end", "INTENT://x", "file:///etc/passwd", "content://x/y",
            "javascript:alert(1)", "data:text/html,hi", "  intent://padded", "in\ttent://x#Intent;end",
        )) {
            val p = plan(u, tabs)
            assertTrue(p is ActionPlan.Blocked || p is ActionPlan.Copy, "$u -> $p")
            assertFalse(p is ActionPlan.ViewUrl || p is ActionPlan.ViewUri, "$u -> $p")
        }
    }

    @Test fun plannerRefusesBlockedEvenIfCalledDirectly() {
        for (u in listOf("intent://x", "file:///x", "content://x", "javascript:1")) {
            assertEquals(ActionPlan.Blocked, ActionPlanner.planUrl(u, tabs), u)
            assertEquals(ActionPlan.Blocked, ActionPlanner.planViewUri(u, ScanMessage.NO_APP_FOR_ACTION), u)
        }
    }

    @Test fun schemelessUrlGetsHttps() {
        assertEquals(ActionPlan.ViewUrl("https://example.com", customTab = false), ActionPlanner.planUrl("example.com", plain))
    }

    // ---- Wi-Fi --------------------------------------------------------------------------------------

    @Test fun wpaWifiGoesThroughAddNetworks() {
        val p = plan("WIFI:T:WPA;S:Cafe;P:password123;;")
        assertTrue(p is ActionPlan.AddWifi)
        assertEquals("Cafe", (p as ActionPlan.AddWifi).wifi.ssid)
    }

    @Test fun wepFallsBackToCopyingThePassword() {
        val p = plan("WIFI:T:WEP;S:Old;P:abcde;;")
        assertEquals(ActionPlan.CopyWifiPassword("abcde", ScanMessage.WEP_PASSWORD_COPIED), p)
    }

    @Test fun openWifiStillAddsNetwork() {
        val p = plan("WIFI:T:nopass;S:Open;;")
        assertTrue(p is ActionPlan.AddWifi)
        assertTrue((p as ActionPlan.AddWifi).wifi is Wifi)
    }

    // ---- intents ------------------------------------------------------------------------------------

    @Test fun contactEventDialSmsMail() {
        assertTrue(plan("MECARD:N:Owen,Sean;TEL:+15550100;;") is ActionPlan.InsertContact)
        assertEquals(ActionPlan.Dial("+391234567"), plan("tel:+391234567"))
        val sms = plan("SMSTO:+15551234567:hello") as ActionPlan.Message
        assertEquals(listOf("+15551234567"), sms.numbers)
        assertEquals("hello", sms.body)
        val mail = plan("mailto:a@b.example?subject=Hi") as ActionPlan.Mail
        assertEquals(listOf("a@b.example"), mail.email.to)
        assertEquals("Hi", mail.email.subject)
    }

    @Test fun geoOpensAsViewUri() {
        assertEquals(ActionPlan.ViewUri("geo:45.4642,9.19"), plan("geo:45.4642,9.19"))
    }

    @Test fun otpUsesViewWithAuthenticatorMessage() {
        val raw = "otpauth://totp/Example:a@b.example?secret=JBSWY3DPEHPK3PXP&issuer=Example"
        assertEquals(ActionPlan.ViewUri(raw, ScanMessage.NO_AUTHENTICATOR), plan(raw))
    }

    @Test fun paymentHandOff() {
        val btc = "bitcoin:175tWpb8K1S7NmH4Zx6rewF9WQrcZv245W?amount=0.5"
        assertEquals(ActionPlan.ViewUri(btc), plan(btc))
        val epc = "BCD\n002\n1\nSCT\nBHBLDEHHXXX\nRed Cross\nDE71110220330123456789\nEUR12"
        assertEquals(ActionPlan.PayShare(epc), plan(epc))
    }

    @Test fun textAndBarcodeCopy() {
        assertEquals(ActionPlan.Copy("hello", sensitive = false), plan("hello"))
        assertEquals(ActionPlan.Copy("4006381333931", sensitive = false), plan("4006381333931", format = "EAN13"))
    }

    @Test fun passkeyDoesNothing() {
        assertEquals(ActionPlan.None, plan("FIDO:/123456"))
    }

    // ---- calendar -----------------------------------------------------------------------------------

    @Test fun timedEventUsesZone() {
        val e = ContentParser.parse("BEGIN:VEVENT\nSUMMARY:Call\nDTSTART:20250601T090000Z\nDTEND:20250601T100000Z\nLOCATION:HQ\nEND:VEVENT") as CalendarEvent
        val p = ActionPlanner.planEvent(e, utc)
        assertEquals("Call", p.title)
        assertEquals("HQ", p.location)
        assertFalse(p.allDay)
        assertEquals(1_748_768_400_000L, p.beginMs)
        assertEquals(1_748_772_000_000L, p.endMs)
    }

    @Test fun floatingTimeFollowsDefaultZone() {
        val e = ContentParser.parse("BEGIN:VEVENT\nSUMMARY:x\nDTSTART:20250601T090000\nEND:VEVENT") as CalendarEvent
        val rome = ActionPlanner.planEvent(e, ZoneId.of("Europe/Rome"))
        val utcPlan = ActionPlanner.planEvent(e, utc)
        assertEquals(2 * 3_600_000L, utcPlan.beginMs!! - rome.beginMs!!)
        assertNull(rome.endMs)
    }

    @Test fun allDayEventUsesUtcMidnightAndExclusiveEnd() {
        val e = ContentParser.parse("BEGIN:VEVENT\nSUMMARY:Holiday\nDTSTART;VALUE=DATE:20251225\nDTEND;VALUE=DATE:20251226\nEND:VEVENT") as CalendarEvent
        val p = ActionPlanner.planEvent(e, ZoneId.of("America/Los_Angeles"))
        assertTrue(p.allDay)
        val dec25 = java.time.LocalDate.of(2025, 12, 25).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(dec25, p.beginMs)
        assertEquals(dec25 + 86_400_000L, p.endMs)
    }

    @Test fun allDayWithoutEndLastsOneDay() {
        val e = ContentParser.parse("BEGIN:VEVENT\nSUMMARY:x\nDTSTART;VALUE=DATE:20251225\nEND:VEVENT") as CalendarEvent
        val p = ActionPlanner.planEvent(e, utc)
        assertEquals(86_400_000L, p.endMs!! - p.beginMs!!)
    }

    @Test fun eventWithoutStartHasNoTimes() {
        val e = ContentParser.parse("BEGIN:VEVENT\nSUMMARY:Oops\nDTSTART:notadate\nEND:VEVENT") as CalendarEvent
        val p = ActionPlanner.planEvent(e, utc)
        assertNull(p.beginMs)
        assertNull(p.endMs)
    }

    @Test fun unusedTypesCompile() {
        // Guards the data classes the launcher reads (Contact / Email fields it forwards to intents).
        val c = ContentParser.parse("MECARD:N:A;TEL:1;TEL:2;EMAIL:a@b.example;;") as Contact
        assertEquals(listOf("1", "2"), c.phones)
        assertTrue(ContentParser.parse("mailto:a@b.example") is Email)
    }
}
