package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.WatchAlarm
import kotlinx.serialization.Serializable

/**
 * The alarms as the owner left them on the Watch page, waiting for the next connection: the whole
 * list as it should be (alarms the watch has keep its id, new ones have none), and the ids of the
 * ones taken off. Only those ids are deleted, so an alarm made on the wrist in the meantime stays.
 */
@Serializable
data class AlarmEdits(val alarms: List<WatchAlarm>, val removed: Set<Int> = emptySet()) {
    /** [alarm] in place of the one at [index], or added after the rest when [index] is null. */
    fun put(index: Int?, alarm: WatchAlarm): AlarmEdits =
        if (index == null || index !in alarms.indices) copy(alarms = alarms + alarm.copy(id = null))
        else copy(alarms = alarms.toMutableList().also { it[index] = alarm.copy(id = alarms[index].id, smart = alarms[index].smart) })

    /** The alarm at [index] taken off; one the watch has is deleted from it. */
    fun remove(index: Int): AlarmEdits {
        val gone = alarms.getOrNull(index) ?: return this
        return AlarmEdits(alarms.filterIndexed { i, _ -> i != index }, removed + listOfNotNull(gone.id))
    }

    companion object {
        /** What the owner's next change starts from: the edits still waiting, or the watch's own list. */
        fun from(onWatch: List<WatchAlarm>, pending: AlarmEdits?): AlarmEdits = pending ?: AlarmEdits(onWatch)
    }
}

/** One command of an [AlarmPlan]. */
sealed interface AlarmStep {
    data class Edit(val alarm: WatchAlarm) : AlarmStep
    data class Delete(val ids: List<Int>) : AlarmStep
    data class Create(val alarm: WatchAlarm) : AlarmStep
}

/** What one connection sends the watch for [AlarmEdits]: edits, deletions and new alarms. */
data class AlarmPlan(val edits: List<WatchAlarm>, val creates: List<WatchAlarm>, val deletes: List<Int>) {
    val isEmpty: Boolean get() = edits.isEmpty() && creates.isEmpty() && deletes.isEmpty()

    /**
     * The order they go out in: edits, then deletions, then new alarms. [alarmPlan] counts the room
     * for new alarms with the deletions done, and the watch holds no more than its maximum, so on a
     * full watch a new alarm sent before the deletion would be refused (Gadgetbridge sends new ones
     * before deleting; xrnfit doesn't). Edits go by the ids from before any deletion, and new alarms
     * carry none, so this order holds whether or not the watch renumbers after a deletion.
     */
    val steps: List<AlarmStep>
        get() = edits.map { AlarmStep.Edit(it) } + listOfNotNull(deletes.takeIf { it.isNotEmpty() }?.let { AlarmStep.Delete(it) }) +
            creates.map { AlarmStep.Create(it) }
}

/**
 * The commands that turn the watch's [onWatch] into [wanted]'s list. An alarm the watch no longer has
 * (deleted on the wrist) isn't made again; a new one the watch already has unclaimed, the same time,
 * days and switch, isn't made twice (a connection that dropped after sending it but before the
 * edits were cleared). New ones beyond [max] alarms, the watch's limit, are left out.
 */
fun alarmPlan(onWatch: List<WatchAlarm>, wanted: AlarmEdits, max: Int? = null): AlarmPlan {
    val byId = onWatch.associateBy { it.id }
    val edits = wanted.alarms.filter { a -> a.id != null && byId[a.id]?.let { !it.sameAs(a) } == true }
    val deletes = wanted.removed.filter { it in byId }.sorted()
    val claimed = wanted.alarms.mapNotNullTo(HashSet()) { it.id }
    val unclaimed = onWatch.filterTo(ArrayList()) { it.id !in claimed && it.id !in wanted.removed }
    var room = (max ?: Int.MAX_VALUE) - (onWatch.size - deletes.size)
    val creates = wanted.alarms.filter { a ->
        if (a.id != null) return@filter false
        val twin = unclaimed.firstOrNull { it.sameAs(a) }
        if (twin != null) {
            unclaimed.remove(twin)
            false
        } else {
            room-- > 0
        }
    }
    return AlarmPlan(edits, creates, deletes)
}

private val DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** An alarm's days in a word or a few: "Once", "Every day", "Weekdays", "Weekends", "Mon Wed Fri". */
fun alarmDays(days: Int): String = when (days and WatchAlarm.EVERY_DAY) {
    0 -> "Once"
    WatchAlarm.EVERY_DAY -> "Every day"
    0b0011111 -> "Weekdays"
    0b1100000 -> "Weekends"
    else -> DAY_NAMES.filterIndexed { i, _ -> days and (1 shl i) != 0 }.joinToString(" ")
}

/** "07:05", the alarm's time as the log and the page show it. */
fun alarmTime(a: WatchAlarm): String = String.format(java.util.Locale.ROOT, "%02d:%02d", a.hour, a.minute)

/** The log's word for an edit: "On" or "Off" when only the switch moved, else "Set". */
fun alarmEditNote(before: WatchAlarm?, after: WatchAlarm): String =
    if (before != null && before.copy(on = after.on).sameAs(after)) (if (after.on) "On" else "Off") else "Set"
