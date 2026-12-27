package com.xern.xrnfit.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.watch.BundledFaces
import com.xern.xrnfit.watch.FaceAsk
import com.xern.xrnfit.watch.FaceOutcome
import com.xern.xrnfit.watch.FacePreview
import com.xern.xrnfit.watch.FaceUpload
import com.xern.xrnfit.watch.proto.WatchFace
import com.xern.xrnfit.watch.removableFaces

/** One of the faces that come with xrnfit ([BundledFaces]), as the gallery shows it: the picture its file carries. */
data class ShippedFace(val id: String, val name: String, val file: String, val kb: Int, val picture: ImageBitmap?)

/** The faces in the app's assets (or those of [names] there), with their pictures; read off the main thread. */
fun loadShippedFaces(context: Context, names: List<String>? = null): List<ShippedFace> {
    val names = names ?: runCatching { context.assets.list(BundledFaces.DIR) }.getOrNull().orEmpty().filter { it.endsWith(".face") }
    val files = names.mapNotNull { n -> shippedBytes(context, n)?.let { n to it } }.toMap()
    return BundledFaces.of(files).map { b ->
        val bytes = files.getValue(b.file)
        val picture = FacePreview.read(bytes)?.let { Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888).asImageBitmap() }
        ShippedFace(b.id, b.short, b.file, (bytes.size + 1023) / 1024, picture)
    }
}

/** The shipped face [file]'s bytes, to go on the watch. */
fun shippedBytes(context: Context, file: String): ByteArray? =
    runCatching { context.assets.open("${BundledFaces.DIR}/$file").use { it.readBytes() } }.getOrNull()

/** Where a face of the gallery is on the watch. */
enum class FaceMark { NONE, ON_WATCH, SHOWING }

internal fun faceMark(id: String, faces: List<WatchFace>?): FaceMark {
    val f = faces?.firstOrNull { it.id == id } ?: return FaceMark.NONE
    return if (f.active) FaceMark.SHOWING else FaceMark.ON_WATCH
}

/** What a tap on a gallery face can do. */
enum class GalleryAct(val label: String) { SHOW("Show"), PUT_ON("Put on"), PUT_ON_AGAIN("Put on again") }

/**
 * What a tap on face [id] offers: put on when it isn't on the watch; show (unless showing) and put
 * on again (an added face, so a newer build replaces the one there) when it is. Nothing while the
 * watch isn't connected ([faces] null) or a face is on its way: one at a time.
 */
internal fun galleryActs(id: String, faces: List<WatchFace>?, upload: FaceUpload?): List<GalleryAct> {
    if (faces == null || upload?.going == true) return emptyList()
    val f = faces.firstOrNull { it.id == id } ?: return listOf(GalleryAct.PUT_ON)
    return listOfNotNull(GalleryAct.SHOW.takeIf { !f.active }, GalleryAct.PUT_ON_AGAIN.takeIf { f.canDelete })
}

/** What the gallery asks for each act ([com.xern.xrnfit.watch.putFace]); null for show, which goes as a plain pick. */
internal fun askFor(act: GalleryAct): FaceAsk? = when (act) {
    GalleryAct.SHOW -> null
    GalleryAct.PUT_ON -> FaceAsk(show = true)
    GalleryAct.PUT_ON_AGAIN -> FaceAsk(show = true, replace = true)
}

/** What the page says of a face's way that ended short of on the watch; null for none (a full watch has its own choice). */
internal fun outcomeTitle(u: FaceUpload?): String? {
    val code = u?.code?.let { " · $it" }.orEmpty()
    return when (u?.outcome) {
        FaceOutcome.ALREADY -> "Already on the watch"
        FaceOutcome.REFUSED -> "Refused$code"
        FaceOutcome.DROPPED -> "Link lost"
        FaceOutcome.MISSING -> "Not listed"
        else -> null
    }
}

/** The page with every face that comes with xrnfit, off the Faces section: a tap shows one or puts it on. */
@Composable
internal fun FaceGalleryPage(v: WatchView, a: WatchActions = WatchActions(), onBack: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    var picked by remember { mutableStateOf<ShippedFace?>(null) }
    Page(false, {}) {
        item {
            DetailBar("Faces", onBack) {
                if (v.faces == null) Text("Not connected", Modifier.padding(end = 8.dp), style = Type.small, color = colors.muted, maxLines = 1)
            }
        }
        v.shipped.chunked(GALLERY_COLUMNS).forEach { row ->
            item(key = row.first().id) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { f ->
                        val going = v.faceUpload?.takeIf { it.going && it.id == f.id }
                        GalleryTile(f, faceMark(f.id, v.faces), going, Modifier.weight(1f)) {
                            if (galleryActs(f.id, v.faces, v.faceUpload).isNotEmpty()) picked = f
                        }
                    }
                    repeat(GALLERY_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    picked?.let { face ->
        val acts = galleryActs(face.id, v.faces, v.faceUpload)
        val close = { picked = null }
        fun act(it: GalleryAct) {
            close()
            when (val ask = askFor(it)) {
                null -> a.face(face.id)
                else -> a.putFace(face, ask)
            }
        }
        GallerySheet(face, faceMark(face.id, v.faces), acts, close, ::act)
    }
    FaceOutcomeDialogs(v, a)
}

private const val GALLERY_COLUMNS = 3

/** The short label under a face: showing, on the watch, or none. */
@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun markLabel(mark: FaceMark): Pair<String, Color>? = when (mark) {
    FaceMark.SHOWING -> "Showing" to colors.accent
    FaceMark.ON_WATCH -> "On watch" to colors.muted
    FaceMark.NONE -> null
}

/** A face of the gallery: its picture in the watch's shape, ringed when showing, with the upload over it while it goes. */
@Composable
private fun GalleryTile(f: ShippedFace, mark: FaceMark, going: FaceUpload?, modifier: Modifier, onClick: () -> Unit) {
    val showing = colors.accent.takeIf { mark == FaceMark.SHOWING }
    FaceCell(f.name, modifier, markLabel(mark), onClick = onClick) {
        FaceScreen(f.picture, Modifier.fillMaxWidth(), ring = showing, badge = showing) { if (going != null) Going(going) }
    }
}

/**
 * A gallery face's sheet: its picture, name and size, then what a tap offers ([galleryActs]): one
 * act beside Cancel, or the acts as rows.
 */
@Composable
private fun GallerySheet(face: ShippedFace, mark: FaceMark, acts: List<GalleryAct>, close: () -> Unit, act: (GalleryAct) -> Unit) =
    Sheet(close) { GalleryBody(face, mark, acts, close, act) }

@Composable
internal fun GalleryBody(face: ShippedFace, mark: FaceMark, acts: List<GalleryAct>, close: () -> Unit, act: (GalleryAct) -> Unit) {
    val sub = listOfNotNull("${face.kb} KB", markLabel(mark)?.first).joinToString(" · ")
    val top: @Composable () -> Unit = { FaceScreen(face.picture, Modifier.width(FACE_SHEET), ring = colors.accent.takeIf { mark == FaceMark.SHOWING }) }
    val only = acts.singleOrNull()
    if (only != null) {
        ConfirmBody(face.name, only.label, { act(only) }, close, sub = sub, top = top)
    } else {
        MenuBody(face.name, acts.map { MenuItem(it.label) { act(it) } }, close, sub = sub, top = top)
    }
}

/** The Faces section's title, with the gallery's way in: "All 13". */
@Composable
internal fun FacesTitle(shipped: Int, open: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.weight(1f)) { SectionTitle("Faces") }
        if (shipped > 0) {
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = open).padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("All $shipped", style = Type.label, color = colors.accent)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = colors.accent)
            }
        }
    }
}

/**
 * How the last face's way ended, once it ended short of on the watch: a full watch offers the faces
 * that may go ([FullChoice]); anything else is said by name. Either clears it ([WatchActions.faceSeen]).
 */
@Composable
internal fun FaceOutcomeDialogs(v: WatchView, a: WatchActions) {
    val u = v.faceUpload ?: return
    if (u.outcome == FaceOutcome.FULL) {
        if (v.faces == null) return
        val removable = removableFaces(v.faces)
        var chosen by remember(u) { mutableStateOf<String?>(null) }
        Sheet(a.faceSeen) { FullBody(removable, chosen, v.faceNow, v.facePictures, { chosen = it }, a.faceSeen) { chosen?.let(a.makeRoom) } }
        return
    }
    val title = outcomeTitle(u) ?: return
    NoticeSheet(title, a.faceSeen, sub = faceLabel(u.name))
}

/** "Watch full": the faces that may come off ([FullChoice]), Cancel, and Remove once one is picked. */
@Composable
internal fun FullBody(
    faces: List<WatchFace>,
    chosen: String?,
    now: FaceNow?,
    pictures: Map<String, ImageBitmap>,
    pick: (String) -> Unit,
    dismiss: () -> Unit,
    remove: () -> Unit,
) {
    SheetBody(
        "Watch full",
        listOf(cancel(dismiss), SheetButton("Remove", PillTone.DANGER, enabled = chosen != null, onClick = remove)),
    ) { FullChoice(faces, chosen, now, pictures, pick) }
}

/** The faces that may come off a full watch, one picked ([chosen]) by a tap: added ones, not the one showing. */
@Composable
internal fun FullChoice(faces: List<WatchFace>, chosen: String?, now: FaceNow?, pictures: Map<String, ImageBitmap>, pick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
        faces.forEach { f ->
            val on = colors.bad.takeIf { f.id == chosen }
            FaceCell(faceLabel(f.name), Modifier.width(FACE_TILE), nameColor = on ?: colors.text, onClick = { pick(f.id) }) {
                FaceScreen(pictures[f.id], Modifier.fillMaxWidth(), ring = on, badge = on, own = OwnFace.of(f.id), now = now)
            }
        }
    }
}
