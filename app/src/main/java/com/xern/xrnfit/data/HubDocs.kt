package com.xern.xrnfit.data

import android.content.Context
import com.xern.xrnfit.BuildConfig
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer

/** How long an answer that reaches today stays fresh, and `api/v1/health`'s. */
const val LIVE_MS = 60_000L

/** How long an answer about days before today stays fresh, unless an upload changes one of them first. */
const val PAST_MS = 24 * 60 * 60_000L

/**
 * How long a whole past calendar year stays fresh, unless an upload changes one of its days first.
 * Not for ever: days also reach the hub by other ways than this phone's uploads (the laptop's
 * history import, a deletion there, a hub update that counts days anew), which nothing here hears of.
 */
const val YEAR_MS = 7 * PAST_MS

/** How many requests go to the hub at once; the rest wait their turn. */
const val HUB_REQUESTS_AT_ONCE = 3

/** How many answers stay in memory. */
private const val IN_MEMORY = 120

private val FROM = Regex("[?&]from=(\\d{4}-\\d{2}-\\d{2})")
private val TO = Regex("[?&]to=(\\d{4}-\\d{2}-\\d{2})")

/** The days [path] asks about, from its `from` and `to`; null for a path without both. */
fun rangeOf(path: String): ClosedRange<LocalDate>? {
    val from = FROM.find(path)?.groupValues?.get(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val to = TO.find(path)?.groupValues?.get(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    return from..to
}

/**
 * How long [path]'s answer stays fresh on [today]: [LIVE_MS] when it reaches today (or names no
 * days, as `api/v1/health`), [PAST_MS] for days before today, and [YEAR_MS] for a whole past
 * calendar year. Anything about days an upload then changes goes stale at once ([HubDocs.touched]).
 */
fun lifeOf(path: String, today: LocalDate): Long {
    val range = rangeOf(path) ?: return LIVE_MS
    val (from, to) = range.start to range.endInclusive
    if (to >= today) return LIVE_MS
    if (from.dayOfYear == 1 && to == LocalDate.of(from.year, 12, 31)) return YEAR_MS
    return PAST_MS
}

/** Whether an upload that changed [days] changes [path]'s answer: a path naming no days may hold any. */
fun touches(path: String, days: Set<LocalDate>): Boolean {
    val range = rangeOf(path) ?: return true
    return days.any { it in range }
}

/**
 * The hub's documents for the whole process: the pages, the totals' years and [com.xern.xrnfit.sync.Moments]
 * all ask here, so one answer serves them all.
 *
 * - Callers asking for one path at once share one request, and at most [limit] go to the hub at a time.
 * - A request runs in [scope], not the caller's: a page leaving doesn't cut off an answer another
 *   caller still waits for. Once nobody waits for it, it is cancelled, which cuts its connection.
 * - An answer is used again while it's fresh ([lifeOf]); [touched] makes stale the ones an upload changed.
 * - Each answer goes to [disk] with its time, so a fresh one is used again after a restart too.
 */
class HubDocs(
    private val ask: suspend (String) -> String,
    private val disk: PageCache?,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = LocalDate::now,
    limit: Int = HUB_REQUESTS_AT_ONCE,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * An answer: its text, when it came (0: too old to go by), its last reading, and the [Flight.number]
     * of the request that brought it (0: read from disk).
     */
    private data class Entry(val text: String, val at: Long, val parsed: Any? = null, val by: String? = null, val from: Long = 0)

    /** A request on its way, how many callers wait for it, and its number, counting up from 1. */
    private class Flight(val number: Long) {
        lateinit var answer: Deferred<String>
        var waiting = 0
        /** An upload changed its days while it was out: its answer may be from before. */
        var stale = false
    }

    private val lock = Any()
    /** The answers read lately, the least used going first; any other is read from disk again. */
    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > IN_MEMORY
    }
    private val flights = HashMap<String, Flight>()
    private var flightsMade = 0L

    /** The last request made before everything was cleared ([clear]): its answer, and any before it, is kept out. */
    private var clearedUpTo = 0L
    private val turns = Semaphore(limit)
    private val changed = MutableStateFlow(0L)

    /** Goes up each time an upload makes answers stale, so pages on screen ask again for theirs. */
    val changes: StateFlow<Long> = changed.asStateFlow()

    /** Whether the answer in memory for [path] can be used without asking. */
    fun isFresh(path: String): Boolean = synchronized(lock) { entries[path] }?.let { fresh(path, it) } == true

    private fun fresh(path: String, e: Entry): Boolean {
        if (e.at <= 0) return false
        return clock() - e.at in 0 until lifeOf(path, today())
    }

    /** The last reading of [path] in memory, fresh or not; null when there's none. */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> cached(path: String, serializer: KSerializer<T>): T? =
        synchronized(lock) { entries[path] }?.takeIf { it.by == serializer.descriptor.serialName }?.parsed as T?

    /** The last answer to [path], from memory or else from disk, fresh or not; null when there's none. */
    suspend fun <T : Any> kept(path: String, serializer: KSerializer<T>): T? {
        cached(path, serializer)?.let { return it }
        val e = synchronized(lock) { entries[path] } ?: fromDisk(path) ?: return null
        return runCatching { read(path, e, serializer) }.getOrNull()
    }

    /** [path]'s answer: the one kept while it's fresh, else the hub's; [force] asks the hub in any case. */
    suspend fun <T : Any> get(path: String, serializer: KSerializer<T>, force: Boolean = false): T {
        if (!force) {
            val e = synchronized(lock) { entries[path] } ?: fromDisk(path)
            if (e != null && fresh(path, e)) runCatching { read(path, e, serializer) }.getOrNull()?.let { return it }
        }
        val text = fetch(path)
        val e = synchronized(lock) { entries[path] }?.takeIf { it.text === text } ?: Entry(text, 0)
        return read(path, e, serializer)
    }

    /**
     * An upload changed the hub's [days] (or, [all], days it can't name, as a deletion's): every
     * answer about one of them goes stale, here and on disk, and [changes] goes up. A request about
     * them already on its way may bring the hub's answer from before the upload: it is kept as stale,
     * and no longer shared, so whoever asks from now on gets a request of their own.
     */
    fun touched(days: Set<LocalDate>, all: Boolean = false) {
        if (!all && days.isEmpty()) return
        val hit = { path: String -> all || touches(path, days) }
        synchronized(lock) {
            entries.replaceAll { path, e -> if (e.at != 0L && hit(path)) e.copy(at = 0) else e }
            flights.entries.removeAll { (path, f) -> hit(path).also { if (it) f.stale = true } }
        }
        runCatching { disk?.markOld(hit) }
        changed.update { it + 1 }
    }

    /**
     * Signing out, or in to another hub or account: every answer goes, from memory and disk, and
     * requests on their way are dropped. One that already has its answer keeps it to its callers.
     */
    suspend fun clear() {
        synchronized(lock) {
            clearedUpTo = flightsMade
            entries.clear()
            flights.values.forEach { it.answer.cancel() }
            flights.clear()
        }
        withContext(io) { runCatching { disk?.clear() } }
        changed.update { it + 1 }
    }

    private suspend fun fromDisk(path: String): Entry? {
        val d = disk ?: return null
        val (text, at) = withContext(io) { d.read(path)?.let { it to d.fetchedAt(path) } } ?: return null
        return synchronized(lock) { entries.getOrPut(path) { Entry(text, at) } }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> read(path: String, e: Entry, serializer: KSerializer<T>): T {
        val name = serializer.descriptor.serialName
        if (e.by == name) return e.parsed as T
        val value = withContext(io) { docJson.decodeFromString(serializer, e.text) }
        synchronized(lock) { if (entries[path] === e) entries[path] = e.copy(parsed = value, by = name) }
        return value
    }

    private suspend fun fetch(path: String): String {
        val flight = synchronized(lock) { flights.getOrPut(path) { flightFor(path) }.also { it.waiting++ } }
        flight.answer.start()
        try {
            return flight.answer.await()
        } finally {
            synchronized(lock) {
                flight.waiting--
                // Nobody waits for it any more: cut it off, rather than let it run its time out on the hub.
                if (flight.waiting == 0 && flight.answer.isActive) {
                    flight.answer.cancel()
                    if (flights[path] === flight) flights.remove(path)
                }
            }
        }
    }

    /**
     * A request for [path], not started yet: it starts once it's in [flights], so its end finds it
     * there unless an upload took it out ([touched]). Called holding [lock].
     */
    private fun flightFor(path: String): Flight {
        val flight = Flight(++flightsMade)
        flight.answer = scope.async(start = CoroutineStart.LAZY) {
            try {
                val text = turns.withPermit { ask(path) }
                val at = clock()
                val kept = synchronized(lock) {
                    if (flight.number <= clearedUpTo) return@synchronized null
                    // One an upload overtook, coming after the answer to a request made since, is older: it's dropped.
                    if ((entries[path]?.from ?: 0L) > flight.number) return@synchronized null
                    val time = if (flight.stale) 0L else at
                    entries[path] = Entry(text, time, from = flight.number)
                    time
                }
                if (kept != null) {
                    withContext(io) {
                        // Looked at again on the disk's turn: a clear that went first wins.
                        runCatching { disk?.write(path, text, kept) { synchronized(lock) { flight.number > clearedUpTo } } }
                        // An upload between the two writes marked the copy on disk old before this one went there.
                        if (kept != 0L && synchronized(lock) { flight.stale }) runCatching { disk?.markOld { it == path } }
                    }
                }
                text
            } finally {
                synchronized(lock) { if (flights[path] === flight) flights.remove(path) }
            }
        }
        return flight
    }

    companion object {
        @Volatile private var one: HubDocs? = null

        /** The process's one [HubDocs], asking the hub this phone is signed in to. */
        fun of(context: Context): HubDocs = one ?: synchronized(this) {
            one ?: run {
                val app = context.applicationContext
                val sessions = SessionStore(app)
                HubDocs(
                    ask = { path ->
                        val session = sessions.load() ?: throw SignedOut()
                        Hub(session.address, session.cookie, session.token).fetch(path)
                    },
                    // An update may read the answers differently: each is asked for again before it's trusted.
                    disk = PageCache(File(app.filesDir, "pages"), version = BuildConfig.VERSION_CODE),
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                )
            }.also { one = it }
        }
    }
}
