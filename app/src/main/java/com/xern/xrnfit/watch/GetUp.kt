package com.xern.xrnfit.watch

import android.content.Context
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.hubOf
import com.xern.xrnfit.health.PHONE_SOURCE
import com.xern.xrnfit.sync.StepRow
import com.xern.xrnfit.watch.activity.Parsed
import com.xern.xrnfit.watch.proto.WatchBody
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** A timed calendar event: when it starts and ends (epoch ms) and whose calendar it is in, and nothing else of it. */
internal data class Busy(val start: Long, val end: Long, val calendar: String)

/** What is read of the hub's calendar: every calendar's name, and the timed events. */
internal class HubCalendar(val names: Set<String>, val events: List<Busy>)

/**
 * "Quiet during": the calendars whose events hold a buzz back. [chosen] exactly, once the owner has
 * picked; until then (null) those named like work or study ([byName]). [known] are the names the hub
 * last gave; null before it has.
 */
data class QuietDuring(val chosen: Set<String>? = null, val known: Set<String>? = null) {
    fun holds(calendar: String): Boolean = if (chosen != null) calendar in chosen else byName(calendar)

    /** No calendar is quiet, so there is nothing to ask the hub. Names not known yet may hold one. */
    val none: Boolean get() = if (chosen != null) chosen.isEmpty() else known?.none(::byName) == true

    /** The calendars to list: a chosen one stays even when the hub no longer has it, so it can be switched off. */
    val listed: List<String> get() = (known.orEmpty() + chosen.orEmpty()).sortedWith(String.CASE_INSENSITIVE_ORDER)

    /** [calendar] switched [on]; the others stay as they showed, and from now on only what was picked is quiet. */
    fun set(calendar: String, on: Boolean): Set<String> = listed.filter(::holds).toSet().let { if (on) it + calendar else it - calendar }

    companion object {
        private val WORDS = setOf(
            "work", "class", "classes", "lecture", "lectures", "uni", "university", "school", "meeting", "meetings", "exam", "exams",
        )
        private val WORD = Regex("[\\p{L}\\p{N}]+")

        /** One of [WORDS] as a whole word: "Work trips", not "Homework". */
        fun byName(calendar: String): Boolean = WORD.findAll(calendar).any { it.value.lowercase(Locale.ROOT) in WORDS }
    }
}

/**
 * What the watch's minute files say of the time up to [until], the end of their last minute (epoch
 * ms, as every time here): sitting [since] the last walk, or since the watch went back on the wrist;
 * the newest heart rate and the watch's resting one.
 */
internal data class WatchSeen(val until: Long, val since: Long, val heartAt: Long, val heart: Int?, val resting: Int?)

/** What is known when "Get up" decides; a time of 0 is one not known. */
internal data class Sitting(
    /** Since when this run of the service has been counting: a restart never buzzes at once. */
    val startedAt: Long,
    /** The last buzz, kept over restarts, so none comes twice. */
    val buzzedAt: Long = 0,
    /** The last round run only for this, and what the count it was for began at ([GetUp.countFrom]). */
    val roundAt: Long = 0,
    val roundFor: Long = 0,
    /** While this lasts nothing is asked of the watch or the hub ([Step.Wait.pause]). */
    val paused: LongRange = LongRange.EMPTY,
    /** The choice of calendars [paused] came from; another choice ends it. Null when it came from something else. */
    val pausedFor: QuietDuring? = null,
    val quiet: QuietDuring = QuietDuring(),
    /** The phone's last walk, looked up at [phoneAt]. */
    val phoneWalk: Long = 0,
    val phoneAt: Long = 0,
    val watch: WatchSeen? = null,
    /** The heart-rate interval as the watch has it: -1 off, 0 smart, else minutes; null not said. */
    val heartEvery: Int? = null,
    /** The watch's answer at [bodyAt] on being worn; null when it gave none. */
    val body: WatchBody? = null,
    val bodyAt: Long = 0,
    /** The calendar as the hub gave it at [busyAt]; null when it didn't. */
    val busy: List<Busy>? = null,
    val busyAt: Long = 0,
    /** Do Not Disturb, a call, or a face on its way to the watch. */
    val notNow: Boolean = false,
)

/** What "Get up" does next. */
internal sealed interface Step {
    /** Nothing before [until] (null: until something changes); with [pause], not even when woken sooner, unless it was [forCalendar] and the calendars were picked anew. */
    data class Wait(val until: Long?, val why: String, val pause: Boolean = false, val forCalendar: Boolean = false) : Step

    /** Look up the phone's last walk. */
    data object Phone : Step

    /** Ask the watch whether it is worn. */
    data object Body : Step

    /** Ask the hub for the calendar. */
    data object Calendar : Step

    /** Fetch the watch's minutes. */
    data object Round : Step

    /** Buzz: [minutes] sat. */
    data class Buzz(val minutes: Int) : Step
}

/**
 * "Get up": a buzz on the watch after so many minutes without a walk. [next] decides everything
 * from what is known; [followSitting] does what it says. Anything unsure is no buzz.
 */
internal object GetUp {
    const val DEFAULT_MIN = 50

    /** The Watch page's choices, in minutes; 0 is off. */
    val CHOICES = listOf(0, 30, 45, 50, 60, 90)

    /**
     * This many steps in a minute, or in two minutes side by side, are a walk. In the minute files
     * a desk's odd minutes hold about a dozen, a few steps across a room 25 to 60, and walking 80
     * and up.
     */
    const val WALK_STEPS = 20

    private const val MIN = 60_000L
    val FROM: LocalTime = LocalTime.of(9, 0)
    val TO: LocalTime = LocalTime.of(21, 0)

    /** The watch's minutes, or an answer, older than this say nothing about now. */
    const val FRESH_MS = 5 * MIN
    const val PHONE_FRESH_MS = MIN

    /** Kept free before an event starts and after it ends. */
    const val EVENT_MARGIN_MS = 5 * MIN

    /** Before looking again at Do Not Disturb, a call or a hub that didn't answer. */
    const val AGAIN_MS = 15 * MIN

    /** Above the resting heart rate by more than this is awake, when the watch doesn't say. */
    const val AWAKE_ABOVE = 5

    /** The longest a worn watch goes between two heart rates: its interval, and one reading that failed or came late. */
    fun heartGapMs(every: Int?): Long = ((every?.takeIf { it > 0 } ?: 10) + 15) * MIN

    fun next(k: Sitting, now: Long, afterMin: Int, zone: ZoneId): Step {
        if (afterMin <= 0) return Step.Wait(null, "off")
        val after = afterMin * MIN
        val from = countFrom(k, now)
        val due = from + after
        val allowed = inHours(maxOf(due, now), zone)
        if (allowed > now) return Step.Wait(allowed, if (due > now) "not due" else "out of hours")
        if (now in k.paused && (k.pausedFor == null || k.pausedFor == k.quiet)) return Step.Wait(k.paused.last + 1, "paused")
        if (now - k.phoneAt !in 0..PHONE_FRESH_MS) return Step.Phone
        if (k.notNow) return Step.Wait(now + AGAIN_MS, "Do Not Disturb, a call or a face", pause = true)

        val watch = k.watch?.takeIf { now - it.until <= FRESH_MS }
        if (watch == null && k.roundFor == from && now - k.roundAt in 0 until after) {
            return Step.Wait(inHours(k.roundAt + after, zone), "no minutes from the watch")
        }

        if (now - k.bodyAt !in 0..FRESH_MS) return Step.Body
        if (k.body != null && (k.body.charging || k.body.worn == false || k.body.asleep == true)) {
            return Step.Wait(inHours(now + after, zone), "off the wrist or asleep", pause = true)
        }
        if (!k.quiet.none) {
            if (now - k.busyAt !in 0..FRESH_MS) return Step.Calendar
            if (k.busy == null) return Step.Wait(now + AGAIN_MS, "no calendar", pause = true, forCalendar = true)
            val free = freeAt(k.busy.filter { k.quiet.holds(it.calendar) }, now)
            if (free > now) return Step.Wait(inHours(free, zone), "a calendar event", pause = true, forCalendar = true)
        }

        if (watch == null) return Step.Round
        val worn = k.heartEvery != -1 && watch.heart != null && now - watch.heartAt <= heartGapMs(k.heartEvery)
        val awake = k.body?.asleep == false || watch.heart != null && watch.resting != null && watch.heart > watch.resting + AWAKE_ABOVE
        if (!worn || !awake) return Step.Wait(now + AGAIN_MS, if (worn) "maybe asleep" else "maybe off the wrist", pause = true)
        return Step.Buzz(((now - satFrom(k, now)) / MIN).toInt())
    }

    /** Since when nobody walked: the later of the phone's walk and the watch's. A time ahead of [now] is from before the clock was set back. */
    private fun satFrom(k: Sitting, now: Long): Long = listOf(k.phoneWalk, k.watch?.since ?: 0L).filter { it <= now }.maxOrNull() ?: 0L

    /** What the minutes are counted from: the last walk, the last buzz or the service's start, whichever is latest. */
    fun countFrom(k: Sitting, now: Long): Long = listOf(satFrom(k, now), k.startedAt, k.buzzedAt).filter { it <= now }.max()

    /** [at], or the next 9:00 when it is outside 9:00 to 21:00. */
    fun inHours(at: Long, zone: ZoneId): Long {
        val local = Instant.ofEpochMilli(at).atZone(zone)
        val time = local.toLocalTime()
        if (time >= FROM && time < TO) return at
        val day = if (time < FROM) local.toLocalDate() else local.toLocalDate().plusDays(1)
        return day.atTime(FROM).atZone(zone).toInstant().toEpochMilli()
    }

    /** When no event is on, about to start or just over: [now], or past the events that follow each other from now. */
    fun freeAt(busy: List<Busy>, now: Long): Long {
        var at = now
        while (true) {
            val on = busy.filter { at >= it.start - EVENT_MARGIN_MS && at < it.end + EVENT_MARGIN_MS }
            at = on.maxOfOrNull { it.end + EVENT_MARGIN_MS } ?: return at
        }
    }

    /** The end of the last of the phone's own records with a walk in it; 0 without one. */
    fun phoneWalk(rows: List<StepRow>): Long = rows.filter { it.source == PHONE_SOURCE && it.steps >= WALK_STEPS }.maxOfOrNull { it.end } ?: 0L

    /** What the kept minute files and summaries in [files] say; null without a minute. */
    fun seen(files: List<Parsed>, heartEvery: Int?): WatchSeen? {
        val minutes = files.filterIsInstance<Parsed.Minutes>().flatMap { it.samples }.sortedBy { it.at }
        if (minutes.isEmpty()) return null
        val gap = heartGapMs(heartEvery)
        var since = 0L
        var heartAt = 0L
        var heart: Int? = null
        minutes.forEachIndexed { i, m ->
            val end = (m.at + 60) * 1000
            if (m.heartRate != null) {
                // The first after a while without: the watch was off the wrist, and nobody's sitting counted.
                if (end - heartAt > gap) since = end
                heartAt = end
                heart = m.heartRate
            }
            val before = minutes.getOrNull(i - 1)?.takeIf { m.at - it.at <= 60 }?.steps ?: 0
            if (m.steps > 0 && m.steps + before >= WALK_STEPS) since = end
        }
        val resting = files.filterIsInstance<Parsed.Summary>().map { it.day }.sortedBy { it.at }.lastOrNull { it.restingHeartRate != null }?.restingHeartRate
        return WatchSeen((minutes.last().at + 60) * 1000, since, heartAt, heart, resting)
    }

    /**
     * How long to sleep of a wait of [restMs]. Android may bring an alarm 75% of its lead late to a
     * sleeping phone, so a long wait goes in parts that end in time even then ([hourAlarmIn]).
     */
    fun napMs(restMs: Long): Long = if (restMs > 10 * MIN) restMs * 4 / 7 else restMs.coerceAtLeast(1_000L)

    /** The notification's number on the watch for the buzz at [at]: a run of its own, after the medals'. */
    fun noteId(at: Long): Int = 0x4E_00_00_00 + ((at / 1000) % 100_000).toInt()

    @Serializable
    private data class Named(val name: String = "")

    @Serializable
    private data class Event(val calendar: String = "", val allDay: Boolean = false, val start: String = "", val end: String = "")

    @Serializable
    private data class Answer(val ready: Boolean = false, val calendars: List<Named>? = null, val events: List<Event>? = null)

    /** Where the hub gives today's and tomorrow's events, each time with its offset, and every calendar's name. */
    fun calendarPath(today: LocalDate): String = "api/v1/calendar?from=$today&to=${today.plusDays(1)}"

    /** The calendars' names and the timed events' times in the hub's answer, and nothing else of it; null for one that can't be gone by. */
    fun calendarFrom(text: String): HubCalendar? = runCatching {
        val answer = docJson.decodeFromString(Answer.serializer(), text)
        if (!answer.ready || answer.calendars == null || answer.events == null) return null
        fun ms(at: String) = OffsetDateTime.parse(at).toInstant().toEpochMilli()
        HubCalendar(
            answer.calendars.map { it.name }.filter { it.isNotBlank() }.toSet(),
            answer.events.filter { !it.allDay }.map { Busy(ms(it.start), ms(it.end), it.calendar) },
        )
    }.getOrNull()
}

/**
 * Asks the hub for the calendar and keeps the calendars' names; null when it has none ready or this
 * phone isn't signed in. Asked directly rather than through HubDocs, which keeps each answer on
 * disk: this one has titles in it.
 */
internal suspend fun askCalendar(context: Context): HubCalendar? = withContext(Dispatchers.IO) {
    val text = hubOf(context)?.fetch(GetUp.calendarPath(LocalDate.now())) ?: return@withContext null
    GetUp.calendarFrom(text)?.also { WatchPrefs(context).calendarsKnown(it.names) }
}

/** What [followSitting] works with: the clock, the setting, the phone, the hub and the watch. */
internal interface GetUpHands {
    val now: Long
    val zone: ZoneId
    val afterMin: Int
    val watch: WatchSeen?
    val heartEvery: Int?
    val notNow: Boolean
    val quiet: QuietDuring
    suspend fun phoneWalk(): Long
    suspend fun body(): WatchBody?

    /** The timed events, with [quiet] knowing the calendars' names after; null without an answer. */
    suspend fun calendar(): List<Busy>?

    /** A round, waited for; [watch] has its minutes after. */
    suspend fun round()
    fun buzz(minutes: Int, at: Long)

    /** Waits, the phone asleep, for [ms] (null: for good), or until woken: the setting changed, or a round ended. */
    suspend fun wait(ms: Long?)
    fun log(text: String)
}

/**
 * Follows the sitting for as long as a link lasts. [load] and [keep] hold what is known from one
 * link to the next, so a link that drops neither starts the count again nor buzzes twice.
 */
internal suspend fun followSitting(hands: GetUpHands, load: () -> Sitting, keep: (Sitting) -> Unit): Nothing {
    var said = ""
    while (true) {
        val now = hands.now
        val k = load().copy(watch = hands.watch, heartEvery = hands.heartEvery, notNow = hands.notNow, quiet = hands.quiet)
        try {
            when (val step = GetUp.next(k, now, hands.afterMin, hands.zone)) {
                is Step.Wait -> {
                    if (step.why != said && step.why != "paused") hands.log("get up: ${step.why}")
                    said = step.why
                    if (step.pause && step.until != null) {
                        keep(k.copy(paused = now until step.until, pausedFor = k.quiet.takeIf { step.forCalendar }))
                    }
                    hands.wait(step.until?.let { GetUp.napMs(it - now) })
                }
                Step.Phone -> keep(k.copy(phoneWalk = hands.phoneWalk(), phoneAt = now))
                Step.Body -> keep(k.copy(body = hands.body(), bodyAt = now))
                Step.Calendar -> keep(k.copy(busy = hands.calendar(), busyAt = now))
                Step.Round -> {
                    // Kept first: a link that ends with the round doesn't have the next one run it again.
                    keep(k.copy(roundAt = now, roundFor = GetUp.countFrom(k, now)))
                    hands.round()
                }
                is Step.Buzz -> {
                    keep(k.copy(buzzedAt = now))
                    hands.buzz(step.minutes, now)
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            hands.log("get up: ${e.javaClass.simpleName}")
            hands.wait(GetUp.AGAIN_MS)
        }
    }
}
