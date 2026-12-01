// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchRequestParserTest {
    private val send = "android.intent.action.SEND"

    @Test fun shortcutActionsMapToScreens() {
        assertEquals(LaunchRequest.Scan, LaunchRequestParser.parse(LaunchActions.SCAN, null, null, null))
        assertEquals(LaunchRequest.Create, LaunchRequestParser.parse(LaunchActions.CREATE, null, null, null))
        assertEquals(LaunchRequest.History, LaunchRequestParser.parse(LaunchActions.HISTORY, null, null, null))
    }

    @Test fun plainLauncherStartIsNotARequest() {
        assertNull(LaunchRequestParser.parse("android.intent.action.MAIN", null, null, null))
        assertNull(LaunchRequestParser.parse(null, null, null, null))
    }

    @Test fun sharedTextIsTrimmedAndCapped() {
        assertEquals(
            LaunchRequest.ShareText("https://example.com"),
            LaunchRequestParser.parse(send, "text/plain", "  https://example.com \n", null),
        )
        val long = "a".repeat(LaunchRequestParser.MAX_SHARED_TEXT + 500)
        val r = LaunchRequestParser.parse(send, "text/plain", long, null) as LaunchRequest.ShareText
        assertEquals(LaunchRequestParser.MAX_SHARED_TEXT, r.text.length)
    }

    @Test fun emptyOrBlankShareIsIgnored() {
        assertNull(LaunchRequestParser.parse(send, "text/plain", "   ", null))
        assertNull(LaunchRequestParser.parse(send, "text/plain", null, null))
    }

    @Test fun sharedImageNeedsAStream() {
        val uri = Any()
        val r = LaunchRequestParser.parse(send, "image/png", null, uri)
        assertTrue(r is LaunchRequest.ShareImage && r.uri === uri)
        assertNull(LaunchRequestParser.parse(send, "image/png", null, null))
    }

    @Test fun otherMimeTypesAreIgnored() {
        assertNull(LaunchRequestParser.parse(send, "application/pdf", "x", Any()))
    }
}
