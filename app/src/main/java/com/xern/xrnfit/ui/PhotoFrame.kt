package com.xern.xrnfit.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * A photo of the watch showing a face, under a frame in the screen's shape: dragged and pinched
 * until the face fills the frame, then Done keeps that part ([Framing.crop]) as the face's picture.
 * For the watch's built-in faces, which no file pictures.
 */
@Composable
internal fun PhotoFrameSheet(title: String, photo: Bitmap, close: () -> Unit, done: (Crop) -> Unit) {
    val image = remember(photo) { photo.asImageBitmap() }
    Sheet(close) { PhotoFrameBody(title, image, close, done) }
}

@Composable
internal fun PhotoFrameBody(title: String, image: ImageBitmap, close: () -> Unit, done: (Crop) -> Unit) {
    var frame by remember { mutableStateOf<Box?>(null) }
    var framed by remember { mutableStateOf<Framed?>(null) }
    SheetBody(
        title,
        listOf(
            cancel(close),
            SheetButton("Done", PillTone.MAIN, onClick = {
                val box = frame
                val f = framed
                if (box != null && f != null) done(Framing.crop(f, image.width, image.height, box)) else close()
            }),
        ),
        scroll = false,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(FRAME_VIEW).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
            val box = Framing.frame(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            // The photo first fills the frame; a new size keeps where it was put, within the frame.
            LaunchedEffect(box) {
                frame = box
                framed = framed?.let { Framing.kept(it, image.width, image.height, box) } ?: Framing.start(image.width, image.height, box)
            }
            Canvas(
                Modifier.matchParentSize().pointerInput(box) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        framed = framed?.let { Framing.moved(it, image.width, image.height, box, centroid.x, centroid.y, pan.x, pan.y, zoom) }
                    }
                },
            ) {
                val f = framed ?: return@Canvas
                drawImage(
                    image,
                    dstOffset = IntOffset(f.x.roundToInt(), f.y.roundToInt()),
                    dstSize = IntSize((image.width * f.scale).roundToInt(), (image.height * f.scale).roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
                val corner = CornerRadius(box.w * CORNER_SHARE)
                val hole = Path().apply { addRoundRect(RoundRect(box.x, box.y, box.x + box.w, box.y + box.h, corner)) }
                // Outside the frame dimmed: what's kept is what's bright.
                clipPath(hole, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.62f)) }
                drawRoundRect(Color.White, Offset(box.x, box.y), Size(box.w, box.h), corner, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

private val FRAME_VIEW = 420.dp
