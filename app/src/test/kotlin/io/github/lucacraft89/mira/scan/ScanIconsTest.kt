// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import org.junit.Test

class ScanIconsTest {
    @Test fun everyIconParsesToNonEmptyPath() {
        for (icon in ScanIcons.all()) {
            assertTrue(icon.root.size > 0, "${icon.name} has no path (malformed path data?)")
        }
    }

    @Test fun everyTypeHasAnIcon() {
        for (t in TypeLabel.entries) assertNotNull(ScanIcons.forType(t))
    }
}
