// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import io.github.lucacraft89.mira.core.scanner.tracker.ScanEvent
import org.junit.Test

class ScanLogicTest {
    // ---- permission ---------------------------------------------------------------------------------

    @Test fun permissionStates() {
        assertEquals(CameraPermissionUi.Granted, cameraPermissionUi(true, false, false))
        assertEquals(CameraPermissionUi.Granted, cameraPermissionUi(true, true, true))
        assertEquals(CameraPermissionUi.AskFirst, cameraPermissionUi(false, false, false))
        assertEquals(CameraPermissionUi.Rationale, cameraPermissionUi(false, true, true))
        assertEquals(CameraPermissionUi.PermanentlyDenied, cameraPermissionUi(false, true, false))
    }

    // ---- events -------------------------------------------------------------------------------------

    private fun newCode(id: Long, text: String = "t$id") = ScanEvent.NewCode(id, DockedCode(text, "QRCode"))

    @Test fun eventsAreHandledOnce() {
        val f = ScanEventFilter()
        val first = f.accept(listOf(newCode(1), newCode(2)))
        assertEquals(listOf(1L, 2L), first.map { it.id })
        assertEquals(2L, f.lastHandledId)
        assertTrue(f.accept(listOf(newCode(1), newCode(2))).isEmpty())
        assertEquals(listOf(3L), f.accept(listOf(newCode(2), newCode(3))).map { it.id })
        assertEquals(3L, f.lastHandledId)
    }

    @Test fun eventsAreOrderedAndIdZeroIsHandled() {
        val f = ScanEventFilter()
        assertEquals(listOf(0L, 5L, 9L), f.accept(listOf(newCode(9), newCode(0), newCode(5))).map { it.id })
        assertEquals(9L, f.lastHandledId)
    }

    @Test fun emptyEventsKeepCursor() {
        val f = ScanEventFilter()
        f.accept(listOf(newCode(4)))
        assertTrue(f.accept(emptyList()).isEmpty())
        assertEquals(4L, f.lastHandledId)
    }

    @Test fun fidoEventsPassThrough() {
        val f = ScanEventFilter()
        val out = f.accept(listOf(ScanEvent.FidoHandoff(1, "FIDO:/1")))
        assertTrue(out.single() is ScanEvent.FidoHandoff)
    }

    // ---- gallery ------------------------------------------------------------------------------------

    @Test fun gallerySelectionCycles() {
        val g = GallerySelection(listOf(DockedCode("a", "QRCode"), DockedCode("b", "QRCode"), DockedCode("c", "QRCode")))
        assertEquals("a", g.current.text)
        assertEquals("b", g.next().current.text)
        assertEquals("a", g.next().next().next().current.text)
        assertEquals("a", GallerySelection(listOf(DockedCode("a", "QRCode"))).next().current.text)
    }

    @Test fun downscaleKeepsAspectAndNeverUpscales() {
        assertEquals(1000 to 500, downscaledSize(1000, 500, 2560))
        assertEquals(2560 to 1280, downscaledSize(8000, 4000, 2560))
        assertEquals(1280 to 2560, downscaledSize(4000, 8000, 2560))
        val (w, h) = downscaledSize(10_000, 1, 2560)
        assertEquals(2560, w)
        assertEquals(1, h)
    }

    // ---- layout -------------------------------------------------------------------------------------

    @Test fun sideRailInLandscapeOrWide() {
        assertFalse(useSideRail(400f, 800f))
        assertFalse(useSideRail(600f, 900f))
        assertTrue(useSideRail(800f, 400f))
        assertTrue(useSideRail(900f, 1200f)) // wide portrait tablet window
        assertFalse(useSideRail(500f, 500f))
    }

    @Test fun zoomFormat() {
        assertEquals("2.4×", formatZoom(2.43f))
        assertEquals("1.0×", formatZoom(1f))
    }

    // ---- label placement ----------------------------------------------------------------------------

    private val quad = listOf(Point(200f, 300f), Point(400f, 300f), Point(400f, 500f), Point(200f, 500f))

    @Test fun labelSitsCenteredAboveTheCode() {
        val (x, y) = labelTopLeft(quad, 100f, 40f, 1000f, 2000f, gap = 10f)
        assertEquals(250f, x)
        assertEquals(250f, y)
    }

    @Test fun labelFlipsBelowWhenNoRoomAbove() {
        val top = listOf(Point(200f, 20f), Point(400f, 20f), Point(400f, 200f), Point(200f, 200f))
        val (_, y) = labelTopLeft(top, 100f, 40f, 1000f, 2000f, gap = 10f)
        assertEquals(210f, y)
    }

    @Test fun labelRespectsToolbarInset() {
        val (_, y) = labelTopLeft(quad, 100f, 40f, 1000f, 2000f, gap = 10f, topInset = 300f)
        assertEquals(510f, y)
    }

    @Test fun labelIsClampedInsideContainer() {
        val edge = listOf(Point(0f, 600f), Point(40f, 600f), Point(40f, 700f), Point(0f, 700f))
        val (x, _) = labelTopLeft(edge, 100f, 40f, 1000f, 2000f, gap = 10f)
        assertEquals(0f, x)
        val right = listOf(Point(960f, 600f), Point(1000f, 600f), Point(1000f, 700f), Point(960f, 700f))
        assertEquals(900f, labelTopLeft(right, 100f, 40f, 1000f, 2000f, gap = 10f).first)
        val bottom = listOf(Point(400f, 1990f), Point(500f, 1990f), Point(500f, 2000f), Point(400f, 2000f))
        assertTrue(labelTopLeft(bottom, 100f, 40f, 1000f, 2000f, gap = 10f).second + 40f <= 2000f)
    }

    @Test fun labelHandlesLabelWiderThanContainer() {
        assertEquals(0f, labelTopLeft(quad, 2000f, 40f, 1000f, 2000f, gap = 10f).first)
    }

    @Test fun eventFilterResetLetsAFreshTrackersLowIdsThrough() {
        val f = ScanEventFilter()
        val code = DockedCode("a", "QRCode")
        // First camera session handled events up to id 5.
        assertEquals(1, f.accept(listOf(ScanEvent.NewCode(5, code))).size)
        // A new controller restarts ids at 1: without a reset these would be dropped (no haptic, no history).
        assertEquals(0, f.accept(listOf(ScanEvent.NewCode(1, code))).size)
        f.reset()
        assertEquals(1, f.accept(listOf(ScanEvent.NewCode(1, code))).size)
    }

    @Test fun gallerySelectPicksByTextAndIgnoresUnknown() {
        val g = GallerySelection(listOf(DockedCode("a", "QRCode"), DockedCode("b", "QRCode")))
        assertEquals("b", g.select("b").current.text)
        assertEquals("a", g.select("zzz").current.text)
    }

    @Test fun fitRectCentresAndScalesToTheLimitingSide() {
        // 1000x500 image in a 500x500 box: scale 0.5, letterboxed vertically.
        val fit = FitRect.of(500, 500, 1000, 500)
        assertEquals(0.5f, fit.scale)
        assertEquals(0f, fit.offsetX)
        assertEquals(125f, fit.offsetY)
        val p = fit.map(io.github.lucacraft89.mira.core.scanner.tracker.Point(1000f, 500f))
        assertEquals(500f, p.x)
        assertEquals(375f, p.y)
        // Degenerate sizes never crash.
        assertEquals(1f, FitRect.of(0, 0, 10, 10).scale)
    }
}
