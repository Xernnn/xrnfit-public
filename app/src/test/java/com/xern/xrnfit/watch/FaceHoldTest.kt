package com.xern.xrnfit.watch

import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.watch.proto.WatchNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What waits while a face's parts go to the watch, so nothing goes beside them. */
class FaceHoldTest {
    private fun note(id: Int, title: String = "Message $id") = ToWatch.Notify(WatchNotification(id, "org.example.chat", "Chat", title, "Hi", "20260101T090000"))

    @Test fun nothing_is_held_while_no_face_goes() {
        val hold = FaceHold()
        assertFalse(hold.hold(note(1)))
        assertFalse(hold.on)
    }

    @Test fun notifications_and_medals_wait_while_a_face_goes_and_go_after_in_order() {
        val hold = FaceHold()
        hold.start()
        val medal = ToWatch.Medal(StepTier.GOLD, "20,480", "2×")
        listOf(note(1), medal, note(2)).forEach { assertTrue(hold.hold(it)) }
        // The rest waits on the service's locks, not here.
        listOf(ToWatch.Goal(5_000.0), ToWatch.Weather, ToWatch.Face("1"), ToWatch.Look).forEach { assertFalse("$it", hold.hold(it)) }
        assertEquals(listOf(note(1), medal, note(2)), hold.end())
        assertFalse(hold.on)
        assertEquals(emptyList<ToWatch>(), hold.end())
    }

    @Test fun a_notification_updated_meanwhile_goes_once_and_one_taken_back_not_at_all() {
        val hold = FaceHold()
        hold.start()
        hold.hold(note(1))
        hold.hold(note(2))
        hold.hold(note(1, "Message 1, edited"))
        val back = ToWatch.Dismiss(2, "org.example.chat", null)
        hold.hold(back)
        assertEquals(listOf(note(1, "Message 1, edited"), back), hold.end())
    }
}
