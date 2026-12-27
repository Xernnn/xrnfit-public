package com.xern.xrnfit.sync

import android.content.Context
import com.xern.xrnfit.data.Marked
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.watch.WatchSteps
import java.time.LocalDate
import kotlinx.serialization.Serializable

/** A day and its steps, as the top 10 keeps them. */
@Serializable
data class RankedDay(val date: String, val steps: Double)

/**
 * What xrnfit knows of today without being open, for the widgets, the alerts and the watch's goal:
 * today's steps as the hub last gave them, this week's, the ten best days before today, and what has
 * been marked already.
 */
@Serializable
data class TodayState(
    val day: String = "",
    val steps: Double? = null,
    val goal: Int = 0,
    /** Monday of [week]. */
    val monday: String = "",
    /** Monday to Sunday; a day still to come, or without steps, is null. */
    val week: List<Double?> = emptyList(),
    /** The ten best days before [topBuilt], highest first. */
    val top: List<RankedDay> = emptyList(),
    val topBuilt: String = "",
    val marked: Marked = Marked(),
    /** The Monday of the last week whose recap went out. */
    val weekRecap: String = "",
    val yearRecap: Int = 0,
    /** The goal last sent to the hub, so it goes again only when it changes. */
    val goalSent: Int = 0,
    /** The watch's own count of its day's steps, from its files after the last round; kept apart from the hub's [steps]. */
    val watch: WatchSteps? = null,
    /**
     * The day's steps as last counted on the phone from Health Connect ([countHere]), by the hub's own
     * rule: the hub's [steps] before an upload has been there and back.
     */
    val local: WatchSteps? = null,
    /** The watch's count last sent to the hub ([WatchStepsUp]), so it goes again only when it climbed. */
    val watchSent: WatchSteps? = null,
) {
    /**
     * Today's steps when [day] is [today], else none yet: a new day starts at 0. Never fewer than
     * the watch's own count for [today] ([todaySteps]), nor than the phone's latest count ([local]).
     */
    fun stepsOn(today: LocalDate): Double? = todaySteps(todaySteps(steps.takeIf { day == today.toString() }, watch, today), local, today)

    /**
     * With the watch's own count [reading] kept. On the same day the highest stands: the count
     * only climbs through a day, and a lower one (from a watch that restarted, say) would take back
     * steps the owner walked.
     */
    fun withWatch(reading: WatchSteps): TodayState {
        val kept = watch?.takeIf { it.epochDay == reading.epochDay && it.steps > reading.steps }
        return copy(watch = kept?.copy(at = reading.at) ?: reading)
    }

    /** This week's steps when [monday] is [today]'s week's, else an empty week. */
    fun weekOf(monday: LocalDate): List<Double?> = if (this.monday == monday.toString()) week else List(7) { null }
}

/**
 * Today's steps: [counted], xrnfit's own count as the hub has it (the higher of the watch and the
 * phone for each quarter hour), but never fewer than the watch's own count from its files
 * on [today] ([watch]). Every figure of today reads it: the Health page, the widgets, the medals,
 * the watch's goal and the faces' count. The hub has the watch's steps for a day only once the
 * day's file comes, after midnight, so until then its count is the phone's, and the watch's face
 * showed fewer steps than the watch itself. A reading from another day says nothing of today.
 */
fun todaySteps(counted: Double?, watch: WatchSteps?, today: LocalDate): Double? {
    val own = watch?.takeIf { it.epochDay == today.toEpochDay() && it.steps > 0 }?.steps?.toDouble() ?: return counted
    return if (counted == null || !(counted >= own)) own else counted
}

/** The later day's of the two counts, or the higher when they're of one day. */
fun moreSteps(a: WatchSteps?, b: WatchSteps?): WatchSteps? = listOfNotNull(a, b).maxWithOrNull(compareBy({ it.epochDay }, { it.steps }))

/** [TodayState], kept in its own preferences file; every change goes through [update], one at a time. */
class TodayStore(context: Context) {
    private val prefs = context.getSharedPreferences("today", Context.MODE_PRIVATE)

    fun load(): TodayState = prefs.getString(KEY, null)?.let { runCatching { docJson.decodeFromString(TodayState.serializer(), it) }.getOrNull() } ?: TodayState()

    fun update(change: (TodayState) -> TodayState): TodayState = synchronized(LOCK) {
        val next = change(load())
        prefs.edit().putString(KEY, docJson.encodeToString(TodayState.serializer(), next)).apply()
        next
    }

    private companion object {
        const val KEY = "state"
        val LOCK = Any()
    }
}
