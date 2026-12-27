package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.WatchAlarm
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/**
 * The alarms the owner's clock app, xrnclk, keeps on the watch ([LentAlarmsProvider]): it rings there some minutes after the
 * phone if nobody has stopped that one, or instead of it. They go beside the owner's own alarms and never in their place: an
 * alarm of the owner's that rings at such a moment anyway is enough, and is neither changed nor deleted.
 */
@Serializable
data class LentAlarms(
    /** The moments asked for, in milliseconds. */
    val times: List<Long> = emptyList(),
    /** Those on the watch that were made for them, with the watch's ids. */
    val ours: List<WatchAlarm> = emptyList(),
    /** Those sent to be made, until a list read back shows them: a connection that dropped in between doesn't make them the owner's. */
    val making: List<WatchAlarm> = emptyList(),
    /** Of [times], those at which the watch was seen to have an alarm that's on. */
    val held: List<Long> = emptyList(),
) {
    /** One moment as the watch knows it, an alarm for the next time its clock says so. */
    private class Slot(val at: Long, zone: ZoneId) {
        val local = Instant.ofEpochMilli(at).atZone(zone)
        val alarm = WatchAlarm(hour = local.hour, minute = local.minute)
        fun rungBy(a: WatchAlarm) = a.on && a.hour == alarm.hour && a.minute == alarm.minute && (a.days == 0 || a.days and (1 shl local.dayOfWeek.value - 1) != 0)
    }

    private fun slots(now: Long, zone: ZoneId): List<Slot> = times.filter { it in now - STAYS..now + REACH }.map { Slot(it, zone) }
    private fun Slot.coming(now: Long) = at > now + SOONEST

    /** Those of [onWatch] that were made here: by their id, or, if the watch has numbered them anew, by their time. */
    private fun mine(onWatch: List<WatchAlarm>): List<WatchAlarm> {
        val left = onWatch.filterTo(ArrayList()) { it.days == 0 }
        return (ours + making).mapNotNull { a ->
            val same = left.filter { it.hour == a.hour && it.minute == a.minute }
            (same.firstOrNull { it.id == a.id } ?: same.firstOrNull())?.also { left -= it }
        }
    }

    /** What has to be sent to a watch with [onWatch] on it. */
    fun edits(onWatch: List<WatchAlarm>, now: Long, zone: ZoneId): AlarmEdits {
        val mine = mine(onWatch)
        val slots = slots(now, zone)
        val kept = mine.filter { a -> slots.any { it.alarm.hour == a.hour && it.alarm.minute == a.minute } }
        // One that has rung has switched itself off, and is on again only for a moment still to come.
        val set = kept.map { a -> if (slots.any { it.coming(now) && it.alarm.hour == a.hour && it.alarm.minute == a.minute }) a.copy(on = true) else a }
        val new = slots.filter { s -> s.coming(now) && kept.none { it.hour == s.alarm.hour && it.minute == s.alarm.minute } && onWatch.none { it !in mine && s.rungBy(it) } }.map { it.alarm }.distinct()
        return AlarmEdits(set + new, (mine - kept.toSet()).mapNotNullTo(LinkedHashSet()) { it.id })
    }

    /** With what a list read from the watch says. */
    fun seen(onWatch: List<WatchAlarm>, now: Long, zone: ZoneId): LentAlarms =
        copy(ours = mine(onWatch), making = emptyList(), held = slots(now, zone).filter { s -> onWatch.any(s::rungBy) }.map { it.at })

    /** Whether the watch still has to be told something. */
    fun waits(now: Long, zone: ZoneId): Boolean {
        val slots = slots(now, zone)
        return making.isNotEmpty() || slots.any { it.coming(now) && it.at !in held } || ours.any { a -> slots.none { it.alarm.hour == a.hour && it.alarm.minute == a.minute } }
    }

    /** The owner makes an alarm on the Watch page that is one of these: it's theirs from now on. */
    fun without(own: AlarmEdits?): LentAlarms = if (own == null) this else copy(ours = ours.filter { a -> own.alarms.none { it.id == a.id || it.id == null && it.sameAs(a) } })

    companion object {
        /** An alarm is for the next time the watch's clock says so, so none a day ahead. */
        const val REACH = 23 * 60 * 60_000L
        /** One that may be ringing isn't deleted under it. */
        const val STAYS = 15 * 60_000L
        /** It takes a moment to get there, and one that's late would ring a day after. */
        const val SOONEST = 20_000L
        const val MOST = 6
    }
}

/**
 * The round for [lent], after the owner's own ([alarmRound]): [onWatch] as just read. [keep] is told what's being made before
 * it's sent. Nothing goes in the page's log: these come and go several times a day. Gives what the watch holds by the end.
 */
suspend fun lentRound(
    lent: LentAlarms,
    onWatch: List<WatchAlarm>,
    now: Long,
    zone: ZoneId,
    request: suspend (ByteArray) -> com.xern.xrnfit.watch.proto.Command,
    send: (ByteArray) -> Unit,
    keep: (LentAlarms) -> Unit,
): Pair<LentAlarms, List<WatchAlarm>> {
    val edits = lent.edits(onWatch, now, zone)
    if (alarmPlan(onWatch, edits).isEmpty) return (lent.seen(onWatch, now, zone) to onWatch).also { keep(it.first) }
    val making = lent.copy(making = edits.alarms.filter { it.id == null })
    keep(making)
    val after = alarmRound(edits, request, send) { _, _ -> }?.alarms ?: return making to onWatch
    return (making.seen(after, now, zone) to after).also { keep(it.first) }
}
