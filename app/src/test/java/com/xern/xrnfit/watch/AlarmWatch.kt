package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.link.LinkClosed
import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Pb
import com.xern.xrnfit.watch.proto.Pr
import com.xern.xrnfit.watch.proto.WatchAlarm

/** Answers 17/0 with its alarms and 17/1 with the lowest free id; takes edits (17/2) and deletions (17/4) without a word, unless it ignores them. */
internal class AlarmWatch(alarms: List<WatchAlarm>, val max: Int = 10) {
    val alarms = alarms.toMutableList()
    var ignoresEdits = false
    var ignoresDeletes = false
    var ignores: Boolean
        get() = ignoresEdits && ignoresDeletes
        set(value) {
            ignoresEdits = value
            ignoresDeletes = value
        }
    var answersCreate = true

    /** The list read this many times, then no answer. */
    var listsAnswered = Int.MAX_VALUE
    var lists = 0

    private fun info(a: WatchAlarm) = Command(Commands.alarmEdit(a)).schedule!!.bytes(3)!!

    private fun alarm(info: ByteArray) = WatchAlarm.list(Pr(Pb().msg(1, Pb().bytes(1, info)).build()))!!.first.single()

    fun request(bytes: ByteArray): Command {
        val c = Command(bytes)
        return when (c.subtype) {
            Commands.ALARMS_GET -> {
                if (++lists > listsAnswered) throw LinkClosed("no answer to 17/0")
                val list = Pb().apply { alarms.forEach { bytes(1, info(it)) } }.uint(2, max)
                Command(Pb().uint(1, 17).uint(2, 0).msg(19, Pb().msg(1, list)).build())
            }
            Commands.ALARM_CREATE -> {
                val id = generateSequence(1) { it + 1 }.first { free -> alarms.none { it.id == free } }
                alarms += alarm(Pb().uint(1, id).bytes(2, c.schedule!!.bytes(2)!!).build())
                if (!answersCreate) throw LinkClosed("no answer to 17/1")
                Command(Pb().uint(1, 17).uint(2, 1).build())
            }
            else -> error("17/${c.subtype} isn't a request")
        }
    }

    fun send(bytes: ByteArray) {
        val c = Command(bytes)
        when (c.subtype) {
            Commands.ALARM_EDIT -> if (!ignoresEdits) alarm(c.schedule!!.bytes(3)!!).let { e -> alarms.replaceAll { if (it.id == e.id) e else it } }
            Commands.ALARM_DELETE -> if (!ignoresDeletes) {
                // deleteAlarm's ids: a repeated field 1, one byte each here.
                val ids = c.schedule!!.bytes(5)!!.toList().chunked(2).map { it[1].toInt() }.toSet()
                alarms.removeAll { it.id in ids }
            }
        }
    }
}
