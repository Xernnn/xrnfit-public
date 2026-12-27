package com.xern.xrnfit.watch

import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * When today's steps are counted again on the phone, for the watch's faces. The count used to reach
 * them only by way of the hub: the phone's steps went up with an upload (hourly, or after a watch
 * round that brought something) and came back as the day's figure, so a walk showed on the wrist
 * minutes to most of an hour late.
 */
internal object StepsSooner {
    /**
     * Between two looks during a walk, and so the least between two sends of a climbing count. With
     * the phone asleep an alarm ends the wait, up to 75% late as Android has it: 45 to about 80
     * seconds. The phone's own counter writes a record about once a minute.
     */
    const val LOOK_EVERY_MS = 45_000L

    /** This many looks in a row without a new step end the walk: about five minutes. */
    const val QUIET_LOOKS = 5

    /** After the phone moved with no steps to show for it (a car, a train), it isn't listened for again for this long. */
    const val NO_STEPS_REST_MS = 5 * 60_000L

    /** A phone without the motion sensor looks this often while it's awake anyway. */
    const val NO_SENSOR_MS = 2 * 60_000L

    /** How long one look may keep the phone awake. */
    const val AWAKE_MS = 15_000L

    /** How long after a raised count goes to the watch the phone may sleep again. */
    const val SEND_MS = 2_000L

    /**
     * The watch's own files are worth a round when the walk has gone on for [DaySteps.WALKING] steps
     * since the last one, [sinceRoundMs] ago: the watch's count may be the higher. The rounds' own
     * pace only noticed a walk at the round after the hour.
     */
    fun roundDue(stepsAtRound: Int?, now: Int, sinceRoundMs: Long): Boolean =
        stepsAtRound != null && now - stepsAtRound >= DaySteps.WALKING && sinceRoundMs >= DaySteps.WALKING_EVERY_MS
}

/**
 * Looks at the steps through each walk, for as long as a link lasts: [moved] waits, the phone
 * asleep, until it's carried somewhere; then [look] (true when the count climbed) every
 * [StepsSooner.LOOK_EVERY_MS], each after a [pause], until it has stood still for
 * [StepsSooner.QUIET_LOOKS]. No alarm is set and nothing wakes the phone while it lies still.
 */
internal suspend fun followWalks(moved: suspend () -> Unit, pause: suspend (Long) -> Unit, rest: suspend (Long) -> Unit, look: suspend () -> Boolean): Nothing {
    while (true) {
        moved()
        var quiet = 0
        var walked = false
        while (true) {
            if (look()) {
                walked = true
                quiet = 0
            } else {
                quiet++
            }
            if (quiet >= StepsSooner.QUIET_LOOKS) break
            pause(StepsSooner.LOOK_EVERY_MS)
        }
        rest(if (walked) 0L else StepsSooner.NO_STEPS_REST_MS)
    }
}

/**
 * Waits for Android's significant-motion sensor: it needs no permission, runs in the phone's
 * low-power core, wakes the phone once when it starts to be carried, and then turns itself off.
 * [woken] runs inside its callback, while Android still holds the phone awake.
 */
internal suspend fun awaitMotion(sensors: SensorManager?, woken: () -> Unit) {
    val sensor = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    val heard = sensor != null && suspendCancellableCoroutine { waiting ->
        val listener = object : TriggerEventListener() {
            override fun onTrigger(event: TriggerEvent?) {
                woken()
                if (waiting.isActive) waiting.resume(true)
            }
        }
        waiting.invokeOnCancellation { sensors.cancelTriggerSensor(listener, sensor) }
        if (!sensors.requestTriggerSensor(listener, sensor) && waiting.isActive) waiting.resume(false)
    }
    if (!heard) delay(StepsSooner.NO_SENSOR_MS)
}
