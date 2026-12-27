package com.xern.xrnfit.sync

import android.content.Context
import android.util.Log
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.records.Record
import com.xern.xrnfit.data.Hub
import com.xern.xrnfit.data.HubDocs
import com.xern.xrnfit.data.HubProblem
import com.xern.xrnfit.data.NotReached
import com.xern.xrnfit.data.Refused
import com.xern.xrnfit.data.Session
import com.xern.xrnfit.data.SessionStore
import com.xern.xrnfit.data.SignedOut
import com.xern.xrnfit.health.HealthData
import com.xern.xrnfit.health.SCALE_SOURCE
import com.xern.xrnfit.health.Up
import com.xern.xrnfit.health.WeightUp
import com.xern.xrnfit.health.AmountUp
import com.xern.xrnfit.health.HeartUp
import com.xern.xrnfit.health.ReadingsUp
import com.xern.xrnfit.health.RestingUp
import com.xern.xrnfit.health.SleepUp
import com.xern.xrnfit.health.StepsUp
import com.xern.xrnfit.watch.StressQueue
import com.xern.xrnfit.health.idsOf
import com.xern.xrnfit.health.sourceOf
import com.xern.xrnfit.health.upOf
import com.xern.xrnfit.scale.DeleteQueue
import com.xern.xrnfit.scale.Deletion
import com.xern.xrnfit.scale.ScaleQueue
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.health.connect.client.records.WeightRecord
import com.xern.xrnfit.health.WATCH_SOURCE

private const val TAG = "xrnfit-upload"
private const val FIRST_LOOK_DAYS = 400L // Health Connect itself only gives 30 days before the first grant
private const val EXPIRED_LOOK_DAYS = 31L // a changes token lasts 30 days

/** How the last upload went, for Settings. */
sealed interface Outcome {
    data class Done(val sent: Sent) : Outcome
    data object NotSignedIn : Outcome
    /** The hub refused the sign-in just now (401): it's forgotten, and nothing is sent until the next. */
    data object LoginRefused : Outcome
    data object NoHealthConnect : Outcome
    data object NoPermission : Outcome
    /** Health Connect won't be read with the app closed; it uploads when opened. */
    data object NeedsOpening : Outcome
    /** [retry]: whether trying again soon could help; a device login that doesn't reach the hub won't. */
    data class Failed(val why: String, val retry: Boolean = true) : Outcome
}

/**
 * Takes what's new in Health Connect to the hub. It keeps Health Connect's changes token and moves
 * it on only after the hub has said yes, so a failure part-way sends the same changes next time,
 * which upserts make harmless.
 */
class Uploader(private val context: Context) {
    private val prefs = context.getSharedPreferences("upload", Context.MODE_PRIVATE)
    private val health = HealthData(context)
    private val removed = RemovedSleeps(context)

    suspend fun run(): Outcome = lock.withLock { runLocked() }

    private suspend fun runLocked(): Outcome {
        val store = SessionStore(context)
        val session = store.load() ?: return note(Outcome.NotSignedIn)
        val hub = Hub(session.address, session.cookie, session.token)
        val sender = Sender({ hub.post("api/health", it) })
        val outcome = upload(
            sender,
            HubDocs.of(context),
            direct = { sendDeletions(sender) + sendRemovals(sender, removed, System.currentTimeMillis(), { Log.i(TAG, it) }) { hub.post("api/health/delete", it) } + sendWeighings(sender) + sendStress(sender) },
            healthConnect = { sendHealthConnect(sender) },
            blocked = { blockedReason() },
        )
        if (outcome == Outcome.LoginRefused) store.forgetCookie()
        if (outcome is Outcome.Done) renewIfOld(store, session, hub)
        return note(outcome)
    }

    private suspend fun blockedReason(): Outcome = when {
        !health.available -> Outcome.NoHealthConnect
        else -> Outcome.NoPermission
    }

    /** Weighings deleted on the phone (a guest's, say): Health Connect doesn't tell the hub, so they go from here. */
    private fun sendDeletions(sender: Sender): Sent {
        val queue = DeleteQueue(context)
        val waiting = queue.all()
        if (waiting.isEmpty()) return Sent()
        return sendDeletions(sender, waiting) { queue.remove(it) }
    }

    /** The scale's weighings go straight to the hub with their impedance, which Health Connect can't hold. */
    private fun sendWeighings(sender: Sender): Sent {
        val queue = ScaleQueue(context)
        val waiting = queue.all()
        if (waiting.isEmpty()) return Sent()
        val ups = waiting.map { WeightUp(it.id, it.at, it.kg, it.impedance, it.fat) }
        val sent = sender.send(SCALE_SOURCE, ups)
        queue.remove(waiting.map { it.id }.toSet())
        tally(ups)
        return sent
    }

    /**
     * The watch's stress, which Health Connect has no kind for, goes straight to the hub too. The
     * watch's file for today comes every round, so its hours are queued again and again as they
     * were: one the hub already has as it is comes off the queue without going again.
     */
    private fun sendStress(sender: Sender): Sent {
        val queue = StressQueue(context)
        val waiting = queue.all()
        if (waiting.isEmpty()) return Sent()
        val prints = StressPrints.parse(prefs.getString(STRESS_SENT, null))
        val fresh = StressPrints.unsent(waiting, prints)
        if (fresh.size < waiting.size) queue.removeSent(waiting - fresh.toSet())
        if (fresh.isEmpty()) return Sent()
        val sent = sender.send(WATCH_SOURCE, fresh)
        queue.removeSent(fresh)
        prefs.edit().putString(STRESS_SENT, StressPrints.format(StressPrints.add(prints, fresh))).apply()
        tally(fresh)
        return sent
    }

    /** Null when Health Connect can't be read at all (missing, or nothing allowed). */
    private suspend fun sendHealthConnect(sender: Sender): Sent? {
        if (!health.available) return null
        val readable = health.granted() intersect HealthData.READ
        if (readable.isEmpty()) return null
        val sent = try {
            health.seedRemoved(removed)
            removeSleeps(sender)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            throw e // can't be read now, as below
        } catch (e: HubProblem) {
            throw e
        } catch (e: Exception) {
            // Tried again next time; the rest must not wait for it.
            Log.w(TAG, "removed sleeps: ${e.javaClass.simpleName}: ${e.message}")
            Sent()
        }
        val token = prefs.getString(TOKEN, null)
        return sent + if (token == null) firstLook(sender, readable, FIRST_LOOK_DAYS) else since(sender, readable, token)
    }

    /**
     * The removed sleeps go from Health Connect, and from the hub by their records' ids too, in case
     * its times differ by a moment. A night that grew from the same start while Undo showed may have
     * gone from the hub with it, so it is sent again.
     */
    private suspend fun removeSleeps(sender: Sender): Sent {
        var sent = Sent()
        for (r in removed.settled(System.currentTimeMillis()).filter { !it.health }) {
            val was = health.removeSleep(r) ?: return sent
            if (was.ids.isNotEmpty()) sent += sender.send(r.source, emptyList(), was.ids)
            sent += sendRecords(sender, was.grown)
            removed.goneFromHealth(r)
        }
        return sent
    }

    /**
     * The token is taken first, so nothing written while reading is missed; it's saved only after.
     * A read the job is stopped in carries on where each kind got to ([FullRead]).
     */
    private suspend fun firstLook(sender: Sender, readable: Set<String>, days: Long): Sent {
        var sent = Sent()
        val what = readable.sorted().joinToString()
        val token = fullRead.run(
            what,
            HealthData.KINDS.keys.toList(),
            System.currentTimeMillis() - days * 86_400_000,
            begin = { health.changesToken() },
            read = { kind, from, each -> health.readAll(kind, Instant.ofEpochMilli(from), readable, each) },
            send = { page -> sent += sendRecords(sender, page) },
        )
        prefs.edit().putString(TOKEN, token).putString(TOKEN_FOR, what).commit()
        return sent
    }

    private val fullRead = FullRead<Record>(
        object : Kept {
            override fun get(key: String): String? = prefs.getString(key, null)
            override fun put(values: Map<String, String?>) {
                val edit = prefs.edit()
                values.forEach { (k, v) -> if (v == null) edit.remove(k) else edit.putString(k, v) }
                edit.commit()
            }
        },
        HealthData::timeOf,
    )

    private suspend fun since(sender: Sender, readable: Set<String>, start: String): Sent {
        // A newly allowed kind has history the token never saw: read everything again.
        if (prefs.getString(TOKEN_FOR, "") != readable.sorted().joinToString()) return firstLook(sender, readable, FIRST_LOOK_DAYS)
        var token = start
        var sent = Sent()
        while (true) {
            val answer = health.changes(token)
            if (answer.changesTokenExpired) {
                prefs.edit().remove(TOKEN).commit()
                return sent + firstLook(sender, readable, EXPIRED_LOOK_DAYS)
            }
            val upserted = answer.changes.filterIsInstance<UpsertionChange>().map { it.record }
            sent += sendRecords(sender, upserted)
            val deleted = answer.changes.filterIsInstance<DeletionChange>().flatMap { idsOf(it.recordId) }
            // Health Connect doesn't say whose record it was, so ask each source it could have been.
            if (deleted.isNotEmpty()) for (source in knownSources()) sent += sender.send(source, emptyList(), deleted)
            token = answer.nextChangesToken
            prefs.edit().putString(TOKEN, token).commit()
            if (!answer.hasMore) return sent
        }
    }

    private fun sendRecords(sender: Sender, records: List<Record>): Sent {
        var sent = Sent()
        val gone = removed.settled(System.currentTimeMillis())
        val bySource = mutableMapOf<String, MutableList<Up>>()
        for (record in records) {
            if (health.isMarker(record)) continue
            val source = sourceOf(record.metadata.dataOrigin.packageName, context.packageName, record is WeightRecord) ?: continue
            upOf(record)?.let { bySource.getOrPut(source) { mutableListOf() } += it }
        }
        for ((source, all) in bySource) {
            remember(source)
            val ups = withoutRemoved(source, all, gone)
            sent += sender.send(source, ups)
            tally(ups)
        }
        return sent
    }

    private fun knownSources(): Set<String> = prefs.getStringSet(SOURCES, emptySet()).orEmpty() + "gadgetbridge" + WATCH_SOURCE

    private fun remember(source: String) {
        val known = prefs.getStringSet(SOURCES, emptySet()).orEmpty()
        if (source !in known) prefs.edit().putStringSet(SOURCES, known + source).commit()
    }

    private fun renewIfOld(store: SessionStore, session: Session, hub: Hub) {
        val now = System.currentTimeMillis()
        if (!session.isOld(now)) return
        // A failed renewal changes nothing: the session holds until it really expires.
        runCatching { hub.renew() }.onSuccess { store.save(session.copy(cookie = it, madeAt = now)) }
    }

    private fun note(outcome: Outcome): Outcome {
        val edit = prefs.edit().putLong(LAST_TRIED, System.currentTimeMillis()).putString(LAST_OUTCOME, describe(outcome))
        if (outcome is Outcome.Done) edit.putLong(LAST_DONE, System.currentTimeMillis())
        edit.apply()
        return outcome
    }

    /** Adds what just went to the hub to today's count, by kind, for the Devices tab. */
    private fun tally(ups: List<Up>, today: java.time.LocalDate = java.time.LocalDate.now()) {
        if (ups.isEmpty()) return
        val counts = sentToday(today).toMutableMap()
        ups.groupingBy(::kindOf).eachCount().forEach { (k, n) -> counts[k] = (counts[k] ?: 0) + n }
        prefs.edit().putString(TALLY_DAY, today.toString()).putString(TALLY, counts.entries.joinToString(";") { "${it.key}=${it.value}" }).apply()
    }

    /** Records sent today, by kind: steps, heart, sleep, weight and the rest by the hub's names. */
    fun sentToday(today: java.time.LocalDate = java.time.LocalDate.now()): Map<String, Int> {
        if (prefs.getString(TALLY_DAY, null) != today.toString()) return emptyMap()
        return prefs.getString(TALLY, "").orEmpty().split(';').mapNotNull { part ->
            val (k, n) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            n.toIntOrNull()?.let { k to it }
        }.toMap()
    }

    val lastDone: Long get() = prefs.getLong(LAST_DONE, 0)
    val lastOutcome: String? get() = prefs.getString(LAST_OUTCOME, null)

    /** Forgets where it was, so the next upload sends everything Health Connect has again, from day one. */
    fun startOver() {
        fullRead.forget(HealthData.KINDS.keys.toList())
        prefs.edit().remove(TOKEN).remove(TOKEN_FOR).remove(STRESS_SENT).apply()
    }

    /**
     * Signed in to another hub or account: the prints are of the stress the last one has, so today's
     * hours, queued again unchanged, go to the new one too instead of coming off the queue unsent.
     */
    fun forgetSentStress() {
        prefs.edit().remove(STRESS_SENT).apply()
    }

    /** How many stress records wait that the hub doesn't have as they are. */
    fun unsentStress(): Int = StressPrints.unsent(StressQueue(context).all(), StressPrints.parse(prefs.getString(STRESS_SENT, null))).size

    companion object {
        private val lock = Mutex()
        private const val TOKEN = "token"
        private const val TOKEN_FOR = "tokenFor"
        private const val SOURCES = "sources"
        private const val LAST_TRIED = "lastTried"
        private const val LAST_DONE = "lastDone"
        private const val LAST_OUTCOME = "lastOutcome"
        private const val TALLY_DAY = "tallyDay"
        private const val TALLY = "tally"
        private const val STRESS_SENT = "stressSent"

        /**
         * One upload through [sender]: what goes straight to the hub ([direct]: deletions, the scale's
         * weighings, the watch's stress), then what's new in Health Connect ([healthConnect]; null when
         * it can't be read at all, and [blocked] says why). Whatever the outcome, what the hub took
         * makes [docs]' answers about those days stale: also when the upload stopped part-way, or
         * Health Connect turned out unreadable after the rest had gone.
         */
        internal suspend fun upload(
            sender: Sender,
            docs: HubDocs,
            direct: () -> Sent,
            healthConnect: suspend () -> Sent?,
            blocked: suspend () -> Outcome,
        ): Outcome {
            val outcome = try {
                val sent = direct()
                healthConnect()?.let { Outcome.Done(sent + it) } ?: blocked()
            } catch (_: SignedOut) {
                Outcome.LoginRefused
            } catch (e: NotReached) {
                Outcome.Failed(e.message ?: "", retry = false)
            } catch (e: SecurityException) {
                Log.i(TAG, "Health Connect said no: ${e.message}")
                Outcome.NeedsOpening
            } catch (e: HubProblem) {
                Outcome.Failed(e.message ?: "The hub didn't answer")
            } catch (e: Exception) {
                Log.w(TAG, "upload stopped: ${e.javaClass.simpleName}")
                Outcome.Failed("Something went wrong (${e.javaClass.simpleName})")
            }
            touch(docs, sender.total)
            return outcome
        }

        /**
         * What the hub took ([sent]) makes [docs]' answers about those days stale, so the pages ask
         * again for those alone; an upload that sent nothing makes nothing stale.
         */
        fun touch(docs: HubDocs, sent: Sent) {
            if (sent.any) docs.touched(sent.days, sent.anyDay)
        }

        /** Each source's deletions in one go; [done] is told each source's as the hub takes them. */
        fun sendDeletions(sender: Sender, waiting: List<Deletion>, done: (List<Deletion>) -> Unit): Sent {
            var sent = Sent()
            for ((source, ds) in waiting.groupBy { it.source }) {
                sent += sender.send(source, emptyList(), ds.map { it.id })
                done(ds)
            }
            return sent
        }

        /**
         * The removed sleeps past undoing go from the hub through [post] (POST /api/health/delete). One
         * it refuses isn't asked again: it stays hidden here, and must not hold up what comes after.
         */
        fun sendRemovals(sender: Sender, list: RemovedSleeps, now: Long, log: (String) -> Unit = {}, post: (String) -> Unit): Sent {
            var sent = Sent()
            for (r in list.settled(now).filter { !it.hub }) {
                try {
                    post(r.hubBody())
                    sent += sender.took(Sent(deleted = 1, anyDay = true))
                } catch (e: Refused) {
                    // A hub that is only down is asked again.
                    if (e.code !in 400..499) throw e
                    log("the hub wouldn't remove a sleep: ${e.code}")
                }
                list.goneFromHub(r)
            }
            return sent
        }

        fun kindOf(u: Up): String = when (u) {
            is StepsUp -> "steps"
            is HeartUp, is RestingUp -> "heart"
            is SleepUp -> "sleep"
            is WeightUp -> "weight"
            is AmountUp -> u.amount.kind
            is ReadingsUp -> u.reading.kind
        }

        /** Whether a [describe]d outcome is a good one, which the Devices tab doesn't need to show. */
        private const val UP_TO_DATE = "Up to date"

        fun fine(note: String): Boolean = note == UP_TO_DATE || note.startsWith("Sent ")

        fun describe(outcome: Outcome): String = when (outcome) {
            is Outcome.Done -> outcome.sent.let { s ->
                if (s.upserted + s.deleted == 0) UP_TO_DATE else "Sent ${s.upserted} records" + (if (s.deleted > 0) ", removed ${s.deleted}" else "")
            } + outcome.sent.skipped.takeIf { it > 0 }?.let { ", skipped $it the hub can't take" }.orEmpty()
            Outcome.NotSignedIn -> "Signed out"
            Outcome.LoginRefused -> "Sign in again"
            Outcome.NoHealthConnect -> "Health Connect isn't on this phone"
            Outcome.NoPermission -> "Health Connect access isn't allowed yet"
            Outcome.NeedsOpening -> "Waiting for xrnfit to be opened"
            is Outcome.Failed -> outcome.why
        }
    }
}
