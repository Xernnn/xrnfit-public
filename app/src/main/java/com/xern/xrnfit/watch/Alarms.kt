package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.WatchAlarm
import kotlinx.serialization.Serializable
import java.io.IOException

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
    val twins = twinsOn(onWatch, wanted)
    var room = (max ?: Int.MAX_VALUE) - (onWatch.size - deletes.size)
    val creates = wanted.alarms.filterIndexed { i, a -> a.id == null && i !in twins && room-- > 0 }
    return AlarmPlan(edits, creates, deletes)
}

/**
 * The alarm on the watch ([onWatch]) that each of [wanted]'s new alarms (no id) already is there, by
 * its place in [wanted]: the first of the same time, days and switch that no alarm of [wanted] claims
 * by its id and that isn't being deleted, each taken once.
 */
private fun twinsOn(onWatch: List<WatchAlarm>, wanted: AlarmEdits): Map<Int, WatchAlarm> {
    val claimed = wanted.alarms.mapNotNullTo(HashSet()) { it.id }
    val unclaimed = onWatch.filterTo(ArrayList()) { it.id !in claimed && it.id !in wanted.removed }
    val twins = HashMap<Int, WatchAlarm>()
    for ((i, a) in wanted.alarms.withIndex()) {
        if (a.id != null) continue
        val twin = unclaimed.firstOrNull { it.sameAs(a) } ?: continue
        unclaimed.remove(twin)
        twins[i] = twin
    }
    return twins
}

/**
 * [edits] with each new alarm the watch now has ([twinsOn]) under the id it has there, so taking it
 * off the page deletes it from the watch, and changing it edits it rather than making another.
 */
fun claimedOn(onWatch: List<WatchAlarm>, edits: AlarmEdits): AlarmEdits {
    val twins = twinsOn(onWatch, edits)
    if (twins.isEmpty()) return edits
    return edits.copy(alarms = edits.alarms.mapIndexed { i, a -> twins[i]?.let { a.copy(id = it.id) } ?: a })
}

/**
 * What an alarm round leaves: the watch's alarms as last read, how many it holds, what of the edits
 * is still to go (null: nothing), and the ids whose deletion took.
 */
data class AlarmRound(val alarms: List<WatchAlarm>, val max: Int?, val left: AlarmEdits?, val deleted: Set<Int> = emptySet())

/**
 * The edits to keep after a round that sent [sent] and read [after] back: what it [left] when nothing
 * changed meanwhile; otherwise the edits made since, less the deletions that took ([deleted]), since
 * those are built on [sent] and the watch may give a deleted alarm's id to a new one. A new alarm of
 * [sent] the watch now has takes its id there in them ([claimedOn]); one taken off or changed
 * meanwhile has that id deleted, so it doesn't stay on the watch (and a changed one is made anew).
 */
fun editsAfterRound(now: AlarmEdits?, sent: AlarmEdits, left: AlarmEdits?, deleted: Set<Int>, after: List<WatchAlarm>): AlarmEdits? = when {
    now == null -> null
    now == sent -> left
    else -> {
        val alarms = now.alarms.toMutableList()
        val removed = LinkedHashSet(now.removed - deleted)
        for ((i, onWatch) in twinsOn(after, sent.copy(removed = sent.removed - deleted))) {
            val id = onWatch.id ?: continue
            val at = alarms.indexOfFirst { it.id == null && it.sameAs(sent.alarms[i]) }
            if (at >= 0) alarms[at] = alarms[at].copy(id = id) else removed += id
        }
        AlarmEdits(alarms, removed)
    }
}

/**
 * One connection's alarms: the watch's list, then for the edits waiting ([pending]) the plan's
 * commands ([AlarmPlan.steps]) and the list read back. Edits and deletions go unanswered, so only
 * the list read back says whether they took, and an edit or deletion is logged only once it shows
 * there; a new alarm is "Added" when the watch answers it. What the list read back still needs is
 * [AlarmRound.left] for the next round, less the deletions that took: the watch may give a deleted
 * alarm's id to a new one, which a deletion kept waiting would then take off. Null when the watch
 * gave no list; a read that fails throws, and the edits stay as they were.
 */
suspend fun alarmRound(
    pending: AlarmEdits?,
    request: suspend (ByteArray) -> Command,
    send: (ByteArray) -> Unit,
    log: (text: String, detail: String) -> Unit,
): AlarmRound? {
    val (before, max) = WatchAlarm.list(request(Commands.alarmsGet()).schedule) ?: return null
    val plan = pending?.let { alarmPlan(before, it, max) }
    if (pending == null || plan == null || plan.isEmpty) return AlarmRound(before, max, left = null)
    for (step in plan.steps) {
        when (step) {
            is AlarmStep.Edit -> send(Commands.alarmEdit(step.alarm))
            is AlarmStep.Delete -> send(Commands.alarmDelete(step.ids))
            is AlarmStep.Create -> try {
                // The watch answers 17/1 with the new id; only then is it "Added".
                request(Commands.alarmCreate(step.alarm)).let { log("Alarm ${alarmTime(step.alarm)}", "Added") }
            } catch (e: IOException) {
                // Unanswered: the list read back says whether the watch made it.
            }
        }
    }
    val (after, maxAfter) = WatchAlarm.list(request(Commands.alarmsGet()).schedule) ?: return AlarmRound(before, max, left = pending)
    val room = maxAfter ?: max
    for (edit in plan.edits) {
        if (after.any { it.id == edit.id && it.sameAs(edit) }) log("Alarm ${alarmTime(edit)}", alarmEditNote(before.firstOrNull { it.id == edit.id }, edit))
    }
    // By what had the id: a new alarm may have it now.
    fun stillThere(id: Int) = before.firstOrNull { it.id == id }?.let { gone -> after.any { it.id == id && it.sameAs(gone) } } == true
    for (id in plan.deletes) {
        if (!stillThere(id)) before.firstOrNull { it.id == id }?.let { log("Alarm ${alarmTime(it)}", "Deleted") }
    }
    // A new alarm the watch made takes the id it has there, so the page can delete or change it.
    val left = claimedOn(after, pending.copy(removed = pending.removed.filterTo(LinkedHashSet(), ::stillThere)))
    val deleted = plan.deletes.filterNotTo(LinkedHashSet(), ::stillThere)
    return AlarmRound(after, room, left.takeUnless { alarmPlan(after, it, room).isEmpty }, deleted)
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
