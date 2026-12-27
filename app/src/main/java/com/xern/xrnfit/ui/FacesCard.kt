package com.xern.xrnfit.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.watch.FaceFile
import com.xern.xrnfit.watch.FacePreview
import com.xern.xrnfit.watch.FaceUpload
import com.xern.xrnfit.watch.proto.WatchFace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The screen's corner as a share of its width (80 of 320 pixels). */
internal const val CORNER_SHARE = 0.25f

/** A face's width in the Faces row and in a sheet's row of faces. */
internal val FACE_TILE = 88.dp

/** A face's width at the top of its own sheet. */
internal val FACE_SHEET = 96.dp

private const val XRNFIT_PREFIX = "xrnfit "

/** A face's name as the app shows it: without "xrnfit ", as the gallery names xrnfit's own. */
internal fun faceLabel(name: String): String = name.removePrefix(XRNFIT_PREFIX).trim().ifEmpty { name }

/**
 * The faces in the Faces row: the one showing first, then the ones added to the watch, then its
 * built-in ones, each as the watch lists them.
 */
internal fun facesInRow(faces: List<WatchFace>): List<WatchFace> {
    val rest = faces.filter { !it.active }
    return faces.filter { it.active } + rest.filter { it.canDelete } + rest.filter { !it.canDelete }
}

/** The gap between two faces in the Faces row. */
internal val FACE_GAP = 12.dp

/**
 * A tile's width for [count] tiles in a row that shows [width] of them: [base] when they all fit;
 * else the width nearest [base] that cuts the last one seen in half, so the row shows it goes on.
 */
internal fun peekTile(width: Float, count: Int, base: Float, gap: Float): Float {
    if (count * base + (count - 1) * gap <= width) return base
    val whole = maxOf(1, Math.round((width - base / 2) / (base + gap)))
    return (width - whole * gap) / (whole + 0.5f)
}

/** What a tap on a face on the watch can do. */
enum class FaceAct { SHOW, PICTURE, DELETE }

/**
 * What a face on the watch offers: Show unless it's showing; Picture for one that isn't one of
 * xrnfit's ([xrnfits], whose picture is always its file's); Delete for one that may go. None: the tap
 * does nothing.
 */
internal fun faceActs(face: WatchFace, xrnfits: Set<String>): List<FaceAct> = listOfNotNull(
    FaceAct.SHOW.takeIf { !face.active },
    FaceAct.PICTURE.takeIf { face.id !in xrnfits && OwnFace.of(face.id) == null },
    FaceAct.DELETE.takeIf { face.deletable },
)

/**
 * The pictures of the faces [ids] on the watch: xrnfit's from the files that come with the app
 * ([bundled]), the very pictures the gallery shows; any other face's kept for it ([kept]).
 */
internal fun <P> facePicturesFor(ids: Collection<String>, bundled: Map<String, P>, kept: Map<String, P>): Map<String, P> =
    kept.filterKeys { it in ids } + bundled.filterKeys { it in ids }

/**
 * A face in the watch's shape: its [picture]; else xrnfit's own drawn with [now]; else one quiet tile,
 * the same for every face without a picture (the watch's built-in ones). [ring] outlines it (the one
 * showing, the one to take off) and [badge] puts a tick in its corner; [over] is drawn in its shape.
 */
@Composable
internal fun FaceScreen(
    picture: ImageBitmap?,
    modifier: Modifier,
    ring: Color? = null,
    badge: Color? = null,
    own: OwnFace? = null,
    now: FaceNow? = null,
    /** A face without a picture that takes a photo ([FaceAct.PICTURE]): its tile says so. */
    takesPhoto: Boolean = false,
    over: @Composable BoxScope.() -> Unit = {},
) {
    BoxWithConstraints(modifier.aspectRatio(FACE_W / FACE_H)) {
        val width = maxWidth
        val shape = RoundedCornerShape(width * CORNER_SHARE)
        val drawn = picture != null || (own != null && now != null)
        Box(Modifier.matchParentSize().clip(shape).background(if (drawn) Color.Black else colors.card2), Alignment.Center) {
            when {
                picture != null -> Image(picture, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                own != null && now != null -> {
                    val ink = faceInk()
                    Canvas(Modifier.matchParentSize()) { drawFace(own, ink, now) }
                }
                else -> Icon(if (takesPhoto) Icons.Outlined.AddPhotoAlternate else Icons.Outlined.Watch, null, Modifier.size(width * 0.3f), tint = colors.faint)
            }
            over()
        }
        Box(Modifier.matchParentSize().border(if (ring != null) 2.dp else 1.dp, ring ?: colors.line, shape))
        if (badge != null) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(width * 0.05f).size(20.dp).clip(CircleShape).background(badge),
                Alignment.Center,
            ) { Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = Color.White) }
        }
    }
}

/** A face on its way, over its picture: the parts sent so far as a ring and a percentage. */
@Composable
internal fun BoxScope.Going(upload: FaceUpload) {
    val share = if (upload.total > 0) upload.sent.toFloat() / upload.total else 0f
    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.6f)), Alignment.Center) {
        CircularProgressIndicator(
            progress = { share },
            modifier = Modifier.size(44.dp),
            color = colors.accent,
            trackColor = Color.White.copy(alpha = 0.2f),
            strokeWidth = 3.dp,
        )
        Text("${(share * 100).toInt()}", style = Type.tiny, color = Color.White)
    }
}

/** A face with its name under it and what it is on the watch ([mark]) under that, as the gallery and the Faces row show one. */
@Composable
internal fun FaceCell(
    name: String,
    modifier: Modifier,
    mark: Pair<String, Color>? = null,
    nameColor: Color = colors.text,
    onClick: (() -> Unit)? = null,
    screen: @Composable () -> Unit,
) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        screen()
        Spacer(Modifier.height(6.dp))
        Text(name, style = Type.label, color = nameColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(mark?.first.orEmpty(), style = Type.tiny, color = mark?.second ?: colors.muted, maxLines = 1)
    }
}

/** Add, in a face's shape: the accent's tint with a plus; after a face failed, a retry in red. */
@Composable
private fun AddScreen(failed: Boolean, modifier: Modifier) {
    val tint = if (failed) colors.bad else colors.accent
    BoxWithConstraints(modifier.aspectRatio(FACE_W / FACE_H)) {
        Box(
            Modifier.matchParentSize().clip(RoundedCornerShape(maxWidth * CORNER_SHARE)).background(tint.copy(alpha = if (colors.dark) 0.16f else 0.10f)),
            Alignment.Center,
        ) {
            Icon(if (failed) Icons.Filled.Refresh else Icons.Filled.Add, "Add face", Modifier.size(28.dp), tint = tint)
        }
    }
}

/**
 * The faces on the watch, one row of the same tiles as the gallery: the one showing first, ringed,
 * then the others, a face on its way, and Add, which reads a face file and puts it on the watch once
 * it's checked ([FaceFile]) and the owner says so. A tap on a face offers Show, Picture (for one that
 * isn't xrnfit's) and Delete (for one that may go). xrnfit's faces show their files' pictures; any
 * other the picture kept for it ([FacePictures]), from a file of the same face or a photo picked with
 * Picture and framed ([PhotoFrameSheet]), else a quiet tile with the add-photo mark. A file of a face already on the watch gives it its picture and nothing
 * is sent.
 */
@Composable
internal fun FacesCard(
    faces: List<WatchFace>,
    upload: FaceUpload?,
    now: FaceNow?,
    pictures: Map<String, ImageBitmap>,
    shipped: List<ShippedFace>,
    a: WatchActions,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<WatchFace?>(null) }
    var deleting by remember { mutableStateOf<WatchFace?>(null) }
    var adding by remember { mutableStateOf<Pair<FaceFile, ByteArray>?>(null) }
    var refused by remember { mutableStateOf<String?>(null) }
    var pictureFor by remember { mutableStateOf<String?>(null) }
    var framing by remember { mutableStateOf<Pair<String, Bitmap>?>(null) }
    val xrnfits = remember(shipped) { shipped.map { it.id }.toSet() }
    fun keep(save: (FacePictures) -> Boolean, otherwise: String) = scope.launch {
        if (withContext(Dispatchers.IO) { save(FacePictures(context)) }) a.picturesChanged() else refused = otherwise
    }
    suspend fun bytesOf(uri: Uri) = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openInputStream(uri)?.use { it.readNBytes(FaceFile.MAX_SIZE + 1) } }.getOrNull()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = bytesOf(uri)
            val face = bytes?.let { FaceFile.read(it) }
            when (val p = pickedFace(face, faces)) {
                is Picked.Refused -> refused = p.why
                Picked.OnWatch -> {
                    // Its picture is kept all the same, so a face added elsewhere gets one; saying so tells the
                    // picker why nothing is uploaded.
                    keep({ pics -> FacePreview.read(bytes!!)?.let { pics.save(face!!.id, it) } ?: false }, "Already on the watch")
                    refused = "Already on the watch"
                }
                Picked.Add -> adding = face!! to bytes!!
            }
        }
    }
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = pictureFor
        pictureFor = null
        if (uri == null || id == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = bytesOf(uri)
            val face = bytes?.let { FaceFile.read(it) }
            when {
                face == null -> {
                    val photo = withContext(Dispatchers.IO) { FacePictures(context).photo(uri) }
                    if (photo == null) refused = "Not a picture" else framing = id to photo
                }
                face.id != id -> refused = "Another face"
                else -> keep({ p -> FacePreview.read(bytes)?.let { p.save(id, it) } ?: false }, "No picture in it")
            }
        }
    }
    FitCard(padding = 0.dp) {
        BoxWithConstraints {
            val row = facesInRow(faces)
            val edge = 16.dp
            val tile = peekTile((maxWidth - edge).value, row.size + 1, FACE_TILE.value, FACE_GAP.value).dp
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = edge, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(FACE_GAP),
            ) {
                row.forEach { f ->
                    val showing = colors.accent.takeIf { f.active }
                    FaceCell(
                        faceLabel(f.name),
                        Modifier.width(tile),
                        mark = if (f.active) "Showing" to colors.accent else null,
                        onClick = if (faceActs(f, xrnfits).isNotEmpty()) ({ picked = f }) else null,
                    ) {
                        FaceScreen(
                            pictures[f.id], Modifier.fillMaxWidth(), ring = showing, badge = showing, own = OwnFace.of(f.id), now = now,
                            takesPhoto = FaceAct.PICTURE in faceActs(f, xrnfits),
                        )
                    }
                }
                if (upload != null && upload.going) {
                    val picture = shipped.firstOrNull { it.id == upload.id }?.picture ?: pictures[upload.id]
                    FaceCell(faceLabel(upload.name), Modifier.width(tile)) {
                        FaceScreen(picture, Modifier.fillMaxWidth()) { Going(upload) }
                    }
                } else {
                    val failed = upload?.failed == true
                    FaceCell(
                        if (failed) "Failed" else "Add",
                        Modifier.width(tile),
                        nameColor = if (failed) colors.bad else colors.text,
                        onClick = { pick.launch(arrayOf("*/*")) },
                    ) { AddScreen(failed, Modifier.fillMaxWidth()) }
                }
            }
        }
    }
    picked?.let { face ->
        FaceMenuSheet(face, pictures[face.id], now, faceActs(face, xrnfits), { picked = null }) { act ->
            when (act) {
                FaceAct.SHOW -> a.face(face.id)
                FaceAct.PICTURE -> {
                    pictureFor = face.id
                    pickPicture.launch(arrayOf("image/*", "*/*"))
                }
                FaceAct.DELETE -> deleting = face
            }
        }
    }
    framing?.let { (id, photo) ->
        PhotoFrameSheet(faceLabel(faces.firstOrNull { it.id == id }?.name.orEmpty()), photo, { framing = null }) { crop ->
            framing = null
            keep({ it.saveFramed(id, photo, crop) }, "Not saved")
        }
    }
    deleting?.let { face ->
        ConfirmSheet(
            "Delete ${faceLabel(face.name)}?", "Delete",
            onAction = {
                deleting = null
                a.deleteFace(face.id)
                keep({ it.delete(face.id); true }, "")
            },
            onDismiss = { deleting = null },
            danger = true,
            top = { FaceScreen(pictures[face.id], Modifier.width(FACE_SHEET), own = OwnFace.of(face.id), now = now) },
        )
    }
    adding?.let { (face, bytes) ->
        val name = faceLabel(face.name.ifEmpty { face.id })
        val preview = remember(bytes) { FacePreview.read(bytes)?.let { Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888).asImageBitmap() } }
        ConfirmSheet(
            "Add $name?", "Add",
            onAction = {
                adding = null
                keep({ p -> FacePreview.read(bytes)?.let { p.save(face.id, it) } ?: true }, "")
                a.addFace(bytes)
            },
            onDismiss = { adding = null },
            sub = "${(bytes.size + 1023) / 1024} KB",
            top = { FaceScreen(preview, Modifier.width(FACE_SHEET), own = OwnFace.of(face.id), now = now) },
        )
    }
    refused?.takeIf { it.isNotEmpty() }?.let { why -> NoticeSheet(why, { refused = null }) }
}

/** A face's sheet off the Faces row: its picture and name, then what it offers ([faceActs]). */
@Composable
internal fun FaceMenuSheet(face: WatchFace, picture: ImageBitmap?, now: FaceNow?, acts: List<FaceAct>, close: () -> Unit, act: (FaceAct) -> Unit) =
    Sheet(close) { FaceMenuBody(face, picture, now, acts, close, act) }

@Composable
internal fun FaceMenuBody(face: WatchFace, picture: ImageBitmap?, now: FaceNow?, acts: List<FaceAct>, close: () -> Unit, act: (FaceAct) -> Unit) {
    MenuBody(
        faceLabel(face.name),
        acts.map { a ->
            when (a) {
                FaceAct.SHOW -> MenuItem("Show", icon = Icons.Outlined.CheckCircle) { act(a) }
                FaceAct.PICTURE -> MenuItem("Picture", icon = Icons.Outlined.Image) { act(a) }
                FaceAct.DELETE -> MenuItem("Delete", colors.bad, Icons.Outlined.Delete) { act(a) }
            }
        },
        close,
        sub = "Showing".takeIf { face.active },
        top = { FaceScreen(picture, Modifier.width(FACE_SHEET), own = OwnFace.of(face.id), now = now, takesPhoto = FaceAct.PICTURE in acts) },
    )
}
