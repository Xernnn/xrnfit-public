package com.xern.xrnfit.sync

import android.content.Context
import android.util.Log
import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.energyPerStep
import com.xern.xrnfit.data.HealthNow
import com.xern.xrnfit.data.Hub
import com.xern.xrnfit.data.HubDocs
import com.xern.xrnfit.data.Profile
import com.xern.xrnfit.data.SessionStore
import com.xern.xrnfit.data.WeatherStore
import com.xern.xrnfit.data.keepWeather
import com.xern.xrnfit.data.momentsDue
import com.xern.xrnfit.data.recapOf
import com.xern.xrnfit.data.topDays
import com.xern.xrnfit.data.weatherFrom
import com.xern.xrnfit.data.weekOf
import com.xern.xrnfit.data.weekRecapDue
import com.xern.xrnfit.data.yearRecap
import com.xern.xrnfit.data.yearRecapDue
import com.xern.xrnfit.data.yearSpans
import com.xern.xrnfit.watch.ToWatch
import com.xern.xrnfit.watch.WatchBus
import com.xern.xrnfit.widget.StepsWidget
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "xrnfit-moments"

/**
 * After an upload that sent something: today's steps and this week's from the hub, into
 * [TodayStore]; then the widgets and the watch's goal when they changed, and any alert or recap
 * that's due ([momentsDue], [weekRecapDue], [yearRecapDue]). The ten best days before today are
 * built once a day. Everything is asked through [HubDocs], so an answer a page just had isn't asked
 * for again, and a past year once fetched stays on disk.
 */
object Moments {
    private val lock = Mutex()

    suspend fun run(context: Context) = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                runLocked(context.applicationContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "stopped: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Whether there's something to do though no upload sent anything: a new day, a top 10 to build, a recap due. */
    fun due(context: Context): Boolean = momentsPending(TodayStore(context).load(), LocalDateTime.now())

    /** An hour with nothing new for the hub: only the weather, which the watch shows. */
    suspend fun weather(context: Context) = lock.withLock {
        withContext(Dispatchers.IO) {
            val hub = SessionStore(context).load()?.let { Hub(it.address, it.cookie, it.token) } ?: return@withContext
            refreshWeather(context, hub)
            WatchBus.post(ToWatch.Weather)
        }
    }

    private suspend fun runLocked(context: Context) {
        val session = SessionStore(context).load() ?: return
        val hub = Hub(session.address, session.cookie, session.token)
        val docs = HubDocs.of(context)
        val goal = Profile(context).stepsGoal
        val store = TodayStore(context)
        val now = docs.get("api/v1/health", HealthNow.serializer())
        val today = runCatching { LocalDate.parse(now.today) }.getOrDefault(LocalDate.now())
        val monday = weekOf(today).first
        val weekDays = days(docs, monday, monday.plusDays(6))
        val week = (0 until 7).map { i -> monday.plusDays(i.toLong()).let { d -> if (d == today) now.steps else weekDays[d] } }
        val old = store.load()
        // The hub's count, never fewer than the watch's own today ([todaySteps]): the medals go by what the watch shows.
        val steps = todaySteps(now.steps, old.watch, today)
        // A year that didn't come leaves the last top 10 standing, and the rest of this run goes on;
        // the years that came are kept, so the next run asks only for the one missing.
        val built = if (old.topBuilt == today.toString()) {
            null
        } else {
            try {
                topBefore(docs, now.held.first?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, today)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "top 10 not built: ${e.javaClass.simpleName}")
                null
            }
        }
        val top = built ?: old.top
        sendGoal(context, hub, goal, old.goalSent)
        // One the watch's service couldn't send goes now, before the hub's figures are asked again next time.
        WatchStepsUp.send(context)
        val (due, marked) = momentsDue(today, steps, goal, top.map { LocalDate.parse(it.date) to it.steps }, old.marked)
        val clock = LocalDateTime.now()
        val weekDue = weekRecapDue(clock, old.weekRecap)?.takeIf { it == monday }
        val yearDue = yearRecapDue(clock, old.yearRecap.takeIf { it > 0 })?.takeIf { it == today.year }
        val next = store.update {
            it.copy(
                day = today.toString(), steps = now.steps, goal = goal, monday = monday.toString(), week = week,
                top = top, topBuilt = if (built != null) today.toString() else it.topBuilt,
                marked = marked,
                weekRecap = weekDue?.toString() ?: it.weekRecap,
                yearRecap = yearDue ?: it.yearRecap,
            )
        }
        val shown = next.stepsOn(today)
        if (Shown.widgets.changed(next.day, shown, goal, next.week)) StepsWidget.refresh(context)
        val energyMoved = refreshEnergyPerStep(context, docs, today)
        // The weather first, so the watch gets it with the steps in one go.
        refreshWeather(context, hub)
        // The same steps: no new goal, but the weather goes as it falls due.
        WatchBus.post(if (Shown.watch.changed(next.day, shown, goal) || energyMoved) ToWatch.Goal(shown) else ToWatch.Weather)
        due.forEach { Records.moment(context, it) }
        if (weekDue != null) {
            val before = days(docs, monday.minusDays(7), monday.minusDays(1))
            val recap = recapOf(week.mapIndexed { i, v -> monday.plusDays(i.toLong()).let { d -> d to if (d == today) steps else v } }, before.toList(), goal)
            Records.week(context, monday, recap, goal)
        }
        if (yearDue != null) {
            val year = days(docs, LocalDate.of(yearDue, 1, 1), today).toMutableMap().also { it[today] = steps }
            val last = days(docs, LocalDate.of(yearDue - 1, 1, 1), LocalDate.of(yearDue - 1, 12, 31))
            Records.year(context, yearRecap(year.toList(), last.toList(), goal, yearDue), goal)
        }
        Midnight.arm(context)
    }

    /**
     * Once a day: kilocalories from moving a step over the two weeks before [today] ([energyPerStep]),
     * which the watch's calorie goal follows unless the owner set one. True when that goal moved. A
     * failure is tried again on the next run.
     */
    private suspend fun refreshEnergyPerStep(context: Context, docs: HubDocs, today: LocalDate): Boolean {
        val profile = Profile(context)
        if (profile.energyPerStepDay == today.toString()) return false
        val before = profile.energyGoalNow
        return try {
            val doc = docs.get("api/v1/health/days?from=${today.minusDays(14)}&to=${today.minusDays(1)}", DaysDoc.serializer())
            profile.energyPerStep = energyPerStep(doc.days)
            profile.energyPerStepDay = today.toString()
            profile.energyGoalNow != before
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "calories goal: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun refreshWeather(context: Context, hub: Hub) {
        runCatching { WeatherStore(context).let { it.save(keepWeather(it.load(), weatherFrom(hub))) } }
            .onFailure { Log.i(TAG, "weather: ${it.javaClass.simpleName}") }
    }

    /** The goal to the hub, for the laptop's bar, when it isn't the one sent last. */
    private fun sendGoal(context: Context, hub: Hub, goal: Int, sent: Int) {
        if (goal == sent) return
        runCatching { hub.post("api/health/goals", """{"steps":$goal}""") }
            .onSuccess { TodayStore(context).update { it.copy(goalSent = goal) } }
            .onFailure { Log.i(TAG, "goal not sent: ${it.javaClass.simpleName}") }
    }
}

/** Each day from [from] to [to] with its steps, as the hub has them. */
internal suspend fun days(docs: HubDocs, from: LocalDate, to: LocalDate): Map<LocalDate, Double?> =
    docs.get("api/v1/health/days?from=$from&to=$to", DaysDoc.serializer()).days
        .mapNotNull { d -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { it to d.steps } }
        .toMap()

/**
 * The ten best days before [today], from [first]'s year on, a calendar year a request; null when
 * the hub doesn't say where its days start. Every year is asked for even when one fails, so each
 * that came is kept ([HubDocs]: a whole past year on disk for a week); then the first failure is thrown.
 */
internal suspend fun topBefore(docs: HubDocs, first: LocalDate?, today: LocalDate): List<RankedDay>? {
    first ?: return null
    val yesterday = today.minusDays(1)
    if (first > yesterday) return emptyList()
    val all = ArrayList<Pair<LocalDate, Double?>>()
    var failed: Exception? = null
    for ((from, to) in yearSpans(first, yesterday)) {
        try {
            all += days(docs, from, to).toList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (failed == null) failed = e
        }
    }
    failed?.let { throw it }
    return topDays(all, 10).map { RankedDay(it.first.toString(), it.second) }
}

/**
 * Whether Moments has something to do at [now] though nothing new went to the hub: a new day (the
 * widgets go back to 0), the top 10 not built today, or the week's or the year's recap due.
 */
internal fun momentsPending(state: TodayState, now: LocalDateTime): Boolean {
    val today = now.toLocalDate().toString()
    return state.day != today || state.topBuilt != today ||
        weekRecapDue(now, state.weekRecap) != null || yearRecapDue(now, state.yearRecap.takeIf { it > 0 }) != null
}
