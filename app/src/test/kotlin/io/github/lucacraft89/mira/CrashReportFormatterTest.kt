// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira

import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReportFormatterTest {
    @Test fun includesDeviceVersionThreadAndStack() {
        val text = CrashReportFormatter.format(IllegalStateException("boom"), "mira-analysis", "Pixel", 35, "0.1.0", 123L)
        assertTrue(text.contains("device    Pixel (API 35)"))
        assertTrue(text.contains("version   0.1.0"))
        assertTrue(text.contains("thread    mira-analysis"))
        assertTrue(text.contains("IllegalStateException: boom"))
        assertTrue(text.contains("CrashReportFormatterTest"))
    }

    @Test fun includesTheCauseChain() {
        val text = CrashReportFormatter.format(RuntimeException("outer", SecurityException("inner cause")), "main", "m", 30, "v", 0)
        assertTrue(text.contains("Caused by: java.lang.SecurityException: inner cause"))
    }

    @Test fun hugeTracesAreTruncated() {
        var e: Throwable = RuntimeException("x")
        repeat(400) { e = RuntimeException("level $it", e) }
        val text = CrashReportFormatter.format(e, "t", "m", 1, "v", 0)
        assertTrue(text.length <= CrashReportFormatter.MAX_CHARS + 400)
        assertTrue(text.contains("truncated"))
    }
}
