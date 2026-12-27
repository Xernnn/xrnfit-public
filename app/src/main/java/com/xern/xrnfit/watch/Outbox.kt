package com.xern.xrnfit.watch

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onSubscription

/**
 * What goes to the watch, and the notifications and the call that wait for it while no link takes
 * them ([WatchBus]).
 *
 * Notifications and calls went to the watch only while the link was up, and the bus kept nothing,
 * so one that came while the watch was a room away, or in the seconds a connection takes to set up,
 * never reached it. Now the last [max] notifications under [keepMs] old wait, and a call still
 * ringing, and a link gets them first ([forLink]): the call, then the notifications oldest first.
 * One taken back meanwhile (removed on the phone; a call answered or ended) leaves the queue rather
 * than going. Everything else (the goal, the weather, faces, medals) is worked out again on
 * connecting, so it goes only to a link that's there, as before.
 */
internal class Outbox(
    private val clock: () -> Long = System::currentTimeMillis,
    private val max: Int = 10,
    private val keepMs: Long = 5 * 60_000L,
) {
    private class Held(val item: ToWatch.Notify, val at: Long)

    private val out = MutableSharedFlow<ToWatch>(extraBufferCapacity = 64)
    private val held = ArrayList<Held>()
    private var call: Held? = null
    private var open = false

    /** What a link sends the watch: what waited first, then each item as it comes, until [close]. One link at a time. */
    val forLink: Flow<ToWatch> = out.onSubscription { opened().forEach { emit(it) } }

    fun post(item: ToWatch) {
        synchronized(this) {
            when {
                open -> out.tryEmit(item)
                item is ToWatch.Notify -> hold(item, clock())
                item is ToWatch.Dismiss -> drop(item.id)
                else -> out.tryEmit(item)
            }
        }
    }

    /** The link that took [forLink] ended: notifications wait again. */
    fun close() {
        synchronized(this) { open = false }
    }

    /** [item] went to a link as it ended, so the watch may not have it: it waits for the next. */
    fun putBack(item: ToWatch.Notify) {
        synchronized(this) { hold(item, clock()) }
    }

    private fun opened(): List<ToWatch> = synchronized(this) {
        open = true
        val now = clock()
        val waiting = listOfNotNull(call) + held
        call = null
        held.clear()
        waiting.filter { now - it.at < keepMs }.map { it.item }
    }

    private fun hold(item: ToWatch.Notify, at: Long) {
        if (item.n.isCall) {
            call = Held(item, at)
            return
        }
        // An update of one waiting replaces it, as it would replace it on the watch.
        held.removeAll { it.item.n.id == item.n.id }
        held += Held(item, at)
        while (held.size > max) held.removeAt(0)
    }

    private fun drop(id: Int) {
        if (call?.item?.n?.id == id) call = null
        held.removeAll { it.item.n.id == id }
    }
}

/**
 * The notifications a link sent the watch, until it acknowledges each ([delivered], the link's). A
 * dead link still takes frames for about 30 s of resends before it's given up on, so one sent then
 * counted as gone, and was lost with the link. Those [undelivered] when the link ends go to the next
 * ([Outbox.putBack]); the watch shows one it did get but didn't ack in its place again.
 */
internal class SentNotes(private val delivered: (Long) -> Boolean) {
    private val sent = ArrayDeque<Pair<ToWatch.Notify, Long>>()

    /** [item] went as the frame at [place] ([com.xern.xrnfit.watch.link.WatchLink.send]). */
    @Synchronized
    fun sent(item: ToWatch.Notify, place: Long) {
        // Frames are acked in order: the ones the watch has are at the front.
        while (sent.isNotEmpty() && delivered(sent.first().second)) sent.removeFirst()
        sent.addLast(item to place)
    }

    /** Notification [id] was taken back on the phone: it isn't to go again. */
    @Synchronized
    fun dismissed(id: Int) {
        sent.removeAll { it.first.n.id == id }
    }

    /** The link ended: the notifications the watch never acknowledged, oldest first; forgotten here after. */
    @Synchronized
    fun undelivered(): List<ToWatch.Notify> = sent.filterNot { delivered(it.second) }.map { it.first }.also { sent.clear() }
}
