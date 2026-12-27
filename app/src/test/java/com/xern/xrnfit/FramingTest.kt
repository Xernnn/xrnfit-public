package com.xern.xrnfit

import com.xern.xrnfit.ui.Box
import com.xern.xrnfit.ui.FACE_H
import com.xern.xrnfit.ui.FACE_W
import com.xern.xrnfit.ui.Framing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Framing a photo of a built-in face in the watch screen's shape. */
class FramingTest {
    private val frame = Box(100f, 50f, 320f, 385f)
    private fun near(expected: Int, actual: Int, within: Int) = assertTrue("$actual, not $expected", kotlin.math.abs(expected - actual) <= within)

    @Test fun the_frame_has_the_screens_shape_and_fits() {
        val f = Framing.frame(1000f, 1200f)
        assertEquals(FACE_W / FACE_H, f.w / f.h, 1e-4f)
        assertTrue(f.w <= 1000f && f.h <= 1200f)
        assertEquals(500f, f.x + f.w / 2, 1e-3f)
        assertEquals(600f, f.y + f.h / 2, 1e-3f)
        val wide = Framing.frame(400f, 2000f)
        assertEquals(FACE_W / FACE_H, wide.w / wide.h, 1e-4f)
        assertTrue(wide.w <= 400f)
    }

    // The old Picture kept the photo's middle at full size: on a photo of a wrist, mostly wrist.
    @Test fun at_first_the_whole_photo_fills_the_frame_and_its_middle_is_kept() {
        val f = Framing.start(4000, 3000, frame)
        assertEquals(385f / 3000, f.scale, 1e-6f)
        val c = Framing.crop(f, 4000, 3000, frame)
        assertEquals(3000, c.height)
        near(2000, c.left + c.width / 2, 2)
    }

    @Test fun a_pinch_on_the_watch_keeps_the_watch() {
        val start = Framing.start(4000, 3000, frame)
        // The watch's screen is at photo pixels 2500..2820 x 1200..1585, which is 1/9.4 of the height.
        val cx = start.x + 2660 * start.scale
        val cy = start.y + 1392 * start.scale
        var f = Framing.moved(start, 4000, 3000, frame, cx, cy, 0f, 0f, 3f)
        f = Framing.moved(f, 4000, 3000, frame, cx, cy, 0f, 0f, 3f)
        // Now pan the watch's middle to the frame's.
        f = Framing.moved(f, 4000, 3000, frame, 0f, 0f, frame.x + frame.w / 2 - (f.x + 2660 * f.scale), frame.y + frame.h / 2 - (f.y + 1392 * f.scale), 1f)
        val c = Framing.crop(f, 4000, 3000, frame)
        near(2660, c.left + c.width / 2, 2)
        near(1392, c.top + c.height / 2, 2)
        near(3000 / 9, c.height, 2)
    }

    @Test fun the_photo_always_covers_the_frame() {
        val start = Framing.start(4000, 3000, frame)
        val out = Framing.moved(start, 4000, 3000, frame, 0f, 0f, 5000f, -5000f, 0.2f)
        assertEquals(start.scale, out.scale, 1e-6f)
        assertTrue(out.x <= frame.x && out.x + 4000 * out.scale >= frame.x + frame.w - 1e-3f)
        assertTrue(out.y <= frame.y && out.y + 3000 * out.scale >= frame.y + frame.h - 1e-3f)
        val c = Framing.crop(out, 4000, 3000, frame)
        assertTrue(c.left >= 0 && c.top >= 0 && c.left + c.width <= 4000 && c.top + c.height <= 3000)
    }

    @Test fun zoom_stops_at_its_most() {
        val start = Framing.start(4000, 3000, frame)
        val f = Framing.moved(start, 4000, 3000, frame, 260f, 240f, 0f, 0f, 1000f)
        assertEquals(start.scale * Framing.MOST_ZOOM, f.scale, 1e-6f)
        assertEquals(3000 / 12, Framing.crop(f, 4000, 3000, frame).height)
    }
}
