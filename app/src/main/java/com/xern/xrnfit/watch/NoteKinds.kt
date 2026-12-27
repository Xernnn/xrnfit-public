package com.xern.xrnfit.watch

import android.content.SharedPreferences
import com.xern.xrnfit.data.docJson
import kotlinx.serialization.Serializable

/** One kind of an app's notifications (Android's notification channel): its [id], the app's own [name] for it, and whether it goes to the watch. */
@Serializable
data class NoteKind(val id: String, val name: String? = null, val on: Boolean = true) {
    /** Its name, or its id when the app gave it none. */
    val label: String get() = name ?: id
}

/**
 * The kinds seen so far from each app, so the Watch page can list them, each with its switch: one goes
 * to the watch until switched off. An app switched off sends none of them ([AppSwitches]).
 */
@Serializable
data class NoteKinds(val byApp: Map<String, List<NoteKind>> = emptyMap()) {
    fun of(pkg: String): List<NoteKind> = byApp[pkg].orEmpty()

    /** Whether [pkg]'s kind [id] goes to the watch. */
    fun on(pkg: String, id: String): Boolean = of(pkg).none { it.id == id && !it.on }

    /** [pkg]'s kind [id] switched [on] on the Watch page. */
    fun set(pkg: String, id: String, on: Boolean): NoteKinds =
        if (of(pkg).none { it.id == id }) this else copy(byApp = byApp + (pkg to of(pkg).map { if (it.id == id) it.copy(on = on) else it }))

    /**
     * [pkg]'s kind [id] seen, called [name] (null: not known now, so a name it had stays). Past
     * [MAX_KINDS] an app's first seen goes, and past [MAX_APPS] the first app's, but never a kind
     * switched off: forgotten, it would be on again.
     */
    fun saw(pkg: String, id: String, name: String?): NoteKinds {
        val old = of(pkg)
        val known = old.firstOrNull { it.id == id }
        if (known != null && (name == null || name == known.name)) return this
        val kinds = if (known != null) old.map { if (it.id == id) it.copy(name = name) else it }
        else (old + NoteKind(id, name)).trimmed(MAX_KINDS, id) { !it.on }
        val apps = byApp + (pkg to kinds)
        return NoteKinds(apps.entries.toList().trimmed(MAX_APPS, pkg, { it.key }) { app -> app.value.any { !it.on } }.associate { it.key to it.value })
    }

    /** The apps with a kind switched off: listed on the Watch page even when they haven't notified lately. */
    val apart: Set<String> get() = byApp.filterValues { kinds -> kinds.any { !it.on } }.keys

    private fun List<NoteKind>.trimmed(max: Int, newest: String, keep: (NoteKind) -> Boolean) = trimmed(max, newest, { it.id }, keep)

    /** At most [max] of these, the first that needn't be kept going first; the [newest] stays. */
    private fun <T> List<T>.trimmed(max: Int, newest: String, key: (T) -> String, keep: (T) -> Boolean): List<T> {
        var over = size - max
        return filterNot { over > 0 && key(it) != newest && !keep(it) && over-- > 0 }
    }

    companion object {
        const val MAX_KINDS = 24
        const val MAX_APPS = 40
    }
}

/** The kind a notification is of, from its channel. */
data class SeenKind(val id: String, val name: String?)

/**
 * The kind of a notification in channel [id] called [name]. A chat app makes a channel for each
 * conversation, under the [parent] it belongs to: that is the kind, and the conversation's name isn't
 * its name.
 */
fun kindOf(id: String?, name: CharSequence?, parent: String?): SeenKind? = when {
    !parent.isNullOrEmpty() && parent != id -> SeenKind(parent, null)
    id.isNullOrEmpty() -> null
    else -> SeenKind(id, clean(name).take(80).ifEmpty { null })
}

/** Whether a notification makes its kind known: one that would go to the watch but for the switches, or the phone being in hand. */
fun showsKind(f: NoteFacts): Boolean = worthSending(f.copy(muted = false, screenOn = false, lastWhenMs = null))

/** Whether [f] stays off the watch by the Watch page's switches: its app's, or its [kind]'s (null when it has none). */
fun kindMuted(f: NoteFacts, switches: AppSwitches, kinds: NoteKinds, kind: String?): Boolean =
    !switches.on(f.packageName) || kind != null && !kinds.on(f.packageName, kind)

/** The Watch page's switches for apps as they are kept: apps switched off, apps switched on, and "Only apps I pick". */
internal fun SharedPreferences.appSwitches() = AppSwitches(
    muted = getStringSet("mutedApps", emptySet()).orEmpty().toSet(),
    picked = getStringSet("pickedApps", emptySet()).orEmpty().toSet(),
    pickedOnly = getBoolean("pickedOnly", false),
)

/** The kinds as they are kept; none before any was seen. */
internal fun SharedPreferences.noteKinds(): NoteKinds =
    getString(NOTE_KINDS, null)?.let { runCatching { docJson.decodeFromString(NoteKinds.serializer(), it) }.getOrNull() } ?: NoteKinds()

/** Changes the kinds: the listener does on a thread of its own, the Watch page on the main one, each with a [WatchPrefs] of its own. */
internal fun SharedPreferences.changeKinds(change: (NoteKinds) -> NoteKinds) = synchronized(KINDS) {
    val old = noteKinds()
    val new = change(old)
    if (new != old) edit().putString(NOTE_KINDS, docJson.encodeToString(NoteKinds.serializer(), new)).apply()
}

private const val NOTE_KINDS = "noteKinds"
private val KINDS = Any()
