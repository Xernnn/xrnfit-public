package com.xern.xrnfit.ui

import kotlin.math.max
import kotlin.math.roundToInt

/** A box on the framing view, in pixels. */
internal data class Box(val x: Float, val y: Float, val w: Float, val h: Float)

/** A part of the photo, in its own pixels. */
internal data class Crop(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * Where a photo of a face sits under the frame of the watch's screen ([FACE_W] by [FACE_H]): drawn
 * at [scale] view pixels a photo pixel with its top left corner at ([x], [y]) on the view. It always
 * covers the frame, so what's kept is all photo.
 */
internal data class Framed(val scale: Float, val x: Float, val y: Float)

internal object Framing {
    /** How far a photo may be zoomed past filling the frame: a watch is small in a photo of a wrist. */
    const val MOST_ZOOM = 12f

    /** The frame on a [viewW] by [viewH] view: the screen's shape, as big as fits with a margin, in the middle. */
    fun frame(viewW: Float, viewH: Float): Box {
        var h = viewH * 0.88f
        var w = h * FACE_W / FACE_H
        if (w > viewW * 0.88f) {
            w = viewW * 0.88f
            h = w * FACE_H / FACE_W
        }
        return Box((viewW - w) / 2, (viewH - h) / 2, w, h)
    }

    /** The least scale at which a [srcW] by [srcH] photo covers [frame]. */
    fun cover(srcW: Int, srcH: Int, frame: Box): Float = max(frame.w / srcW, frame.h / srcH)

    /** The photo filling the frame, its middle in the frame's. */
    fun start(srcW: Int, srcH: Int, frame: Box): Framed {
        val s = cover(srcW, srcH, frame)
        return Framed(s, frame.x + (frame.w - srcW * s) / 2, frame.y + (frame.h - srcH * s) / 2)
    }

    /**
     * [f] moved by ([panX], [panY]) and zoomed by [zoom] about the point ([cx], [cy]), as a pinch does;
     * the scale kept between covering the frame and [MOST_ZOOM] times that, and the photo kept over
     * the whole frame.
     */
    fun moved(f: Framed, srcW: Int, srcH: Int, frame: Box, cx: Float, cy: Float, panX: Float, panY: Float, zoom: Float): Framed {
        val least = cover(srcW, srcH, frame)
        val s = (f.scale * zoom).coerceIn(least, least * MOST_ZOOM)
        val k = s / f.scale
        return kept(Framed(s, cx - (cx - f.x) * k + panX, cy - (cy - f.y) * k + panY), srcW, srcH, frame)
    }

    /** [f] with the photo over the whole frame: no edge of it inside the frame. */
    fun kept(f: Framed, srcW: Int, srcH: Int, frame: Box): Framed {
        val x = f.x.coerceIn(frame.x + frame.w - srcW * f.scale, frame.x)
        val y = f.y.coerceIn(frame.y + frame.h - srcH * f.scale, frame.y)
        return f.copy(x = x, y = y)
    }

    /** The part of the photo under the frame. */
    fun crop(f: Framed, srcW: Int, srcH: Int, frame: Box): Crop {
        val left = ((frame.x - f.x) / f.scale).roundToInt().coerceIn(0, srcW - 1)
        val top = ((frame.y - f.y) / f.scale).roundToInt().coerceIn(0, srcH - 1)
        val width = (frame.w / f.scale).roundToInt().coerceIn(1, srcW - left)
        val height = (frame.h / f.scale).roundToInt().coerceIn(1, srcH - top)
        return Crop(left, top, width, height)
    }
}
