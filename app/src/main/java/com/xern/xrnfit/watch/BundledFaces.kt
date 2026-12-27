package com.xern.xrnfit.watch

/**
 * One of xrnfit's own faces that come with the app, in assets/faces as tools/watchface compiled
 * them, ready to go on the watch from the Watch page's gallery.
 */
data class BundledFace(val file: String, val face: FaceFile) {
    val id: String get() = face.id

    /** Its name without "xrnfit ": "Edge". */
    val short: String get() = face.name.removePrefix(PREFIX).trim().ifEmpty { face.id }

    private companion object {
        const val PREFIX = "xrnfit "
    }
}

object BundledFaces {
    /** The folder in the app's assets. */
    const val DIR = "faces"

    /**
     * The faces among [files] (file name to its bytes) that may go on this watch ([FaceFile.problem]),
     * one an id, in the order of their ids (the order tools/watchface gave them). Anything else is
     * left out, so a stray file never reaches the watch.
     */
    fun of(files: Map<String, ByteArray>): List<BundledFace> =
        files.entries.sortedBy { it.key }
            .mapNotNull { (name, bytes) -> FaceFile.read(bytes)?.takeIf { it.problem == null }?.let { BundledFace(name, it) } }
            .distinctBy { it.id }
            .sortedBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
}
