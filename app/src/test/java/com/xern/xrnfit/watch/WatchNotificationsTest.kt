package com.xern.xrnfit.watch

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Which notifications reach the watch: Gadgetbridge's default rules. */
class WatchNotificationsTest {
    private val chat = NoteFacts(
        packageName = "org.example.chat", own = false, ongoing = false, groupSummary = false, localOnly = false,
        importance = NotificationManager.IMPORTANCE_HIGH, media = false, screenOn = false, whenMs = 2_000, lastWhenMs = 1_000, hasText = true,
    )

    @Test fun an_ordinary_message_goes_to_the_watch() = assertTrue(worthSending(chat))

    @Test fun nothing_goes_while_the_phone_is_in_hand() = assertFalse(worthSending(chat.copy(screenOn = true)))

    @Test fun ongoing_silent_media_summaries_and_own_ones_stay_on_the_phone() {
        assertFalse(worthSending(chat.copy(ongoing = true)))
        assertFalse(worthSending(chat.copy(importance = NotificationManager.IMPORTANCE_LOW)))
        assertFalse(worthSending(chat.copy(media = true)))
        assertFalse(worthSending(chat.copy(groupSummary = true)))
        assertFalse(worthSending(chat.copy(own = true)))
        assertFalse(worthSending(chat.copy(localOnly = true)))
        assertFalse(worthSending(chat.copy(packageName = "com.android.systemui")))
    }

    @Test fun an_update_of_the_same_notification_is_not_sent_twice() {
        assertFalse(worthSending(chat.copy(whenMs = 1_000)))
        assertTrue(worthSending(chat.copy(lastWhenMs = null)))
    }

    @Test fun one_without_any_text_is_left_out() = assertFalse(worthSending(chat.copy(hasText = false)))

    @Test fun the_watch_gets_local_time_and_no_control_characters() {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Australia/Sydney"))
            assertEquals("20261115T221500", watchTime(1794741300_000L))
        } finally {
            TimeZone.setDefault(saved)
        }
        assertEquals("Hi\nthere", clean("\u0007Hi\nthere\u0000 "))
    }
}
