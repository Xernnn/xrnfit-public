package com.xern.xrnfit.watch

import android.media.session.PlaybackState
import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.MediaKey
import com.xern.xrnfit.watch.proto.Pb
import com.xern.xrnfit.watch.proto.Reports
import com.xern.xrnfit.watch.proto.WatchMusic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun ByteArray.hex(): String = joinToString("") { "%02X".format(it) }

/** The watch's music screen: what it's sent (wear_media.proto's MusicInfo), its buttons, and when it's told again. */
class WatchMusicTest {
    private val playing = WatchMusic(WatchMusic.State.PLAYING, 47, "Made-up Song", "The Examples", positionS = 65, durationS = 214)

    /** 18/2 as the watch sends it: music (20) { mediaKey (2) { key 1, volume 2 } }. */
    private fun button(code: Int, volume: Int? = null): Command =
        Command(Pb().uint(1, 18).uint(2, 2).msg(20, Pb().msg(2, Pb().uint(1, code).apply { if (volume != null) uint(2, volume) })).build())

    // ---- what the watch is sent -------------------------------------------------------------------

    @Test fun a_playing_track_is_every_musicinfo_field_in_field_order() {
        // 18/1, music (20) { musicInfo (1) { state 1, volume 47, track "Tune", artist "Band", position 5, duration 200 } }
        val bytes = Commands.music(WatchMusic(WatchMusic.State.PLAYING, 47, "Tune", "Band", positionS = 5, durationS = 200))
        assertEquals("08121001A201170A150801102F220454756E652A0442616E64300538C801", bytes.hex())
    }

    @Test fun a_playing_track_reads_back_as_sent() {
        val c = Command(Commands.music(playing))
        assertEquals(18, c.type)
        assertEquals(Commands.MUSIC_STATE, c.subtype)
        val info = c.music!!.msg(1)!!
        assertEquals(1, info.int(1))
        assertEquals(47, info.int(2))
        assertFalse(info.has(3)) // not in Gadgetbridge's MusicInfo: no album
        assertEquals("Made-up Song", info.string(4))
        assertEquals("The Examples", info.string(5))
        assertEquals(65, info.int(6))
        assertEquals(214, info.int(7))
    }

    @Test fun a_paused_track_keeps_its_place_and_sends_zeros_as_proto2_does() {
        val paused = WatchMusic(WatchMusic.State.PAUSED, 0, "Made-up Ballad", "", positionS = 61, durationS = 0)
        val info = Command(Commands.music(paused)).music!!.msg(1)!!
        assertEquals(2, info.int(1))
        assertEquals(0, info.int(2))
        assertEquals("", info.string(5))
        assertEquals(61, info.int(6))
        assertEquals(0, info.int(7)) // a live stream: no length
    }

    @Test fun nothing_playing_is_the_state_and_the_volume_alone() {
        assertEquals("08121001A201060A0408001032", Commands.music(WatchMusic(WatchMusic.State.NOTHING, 50, "left over", "x", 9, 9)).hex())
        assertEquals(Commands.nothingPlaying(50).hex(), Commands.music(WatchMusic(WatchMusic.State.NOTHING, 50)).hex())
    }

    @Test fun the_volume_is_kept_between_0_and_100() {
        assertEquals(100, Command(Commands.music(playing.copy(volume = 130))).music!!.msg(1)!!.int(2))
        assertEquals(0, Command(Commands.music(playing.copy(volume = -5))).music!!.msg(1)!!.int(2))
        assertEquals(0, Command(Commands.music(playing.copy(positionS = -1))).music!!.msg(1)!!.int(6))
    }

    @Test fun the_volume_is_a_rounded_percentage_of_the_media_streams_steps() {
        assertEquals(47, volumePercent(7, 15)) // 46.7: Gadgetbridge rounds
        assertEquals(100, volumePercent(15, 15))
        assertEquals(0, volumePercent(0, 15))
        assertEquals(0, volumePercent(3, 0))
        assertEquals(100, volumePercent(20, 15))
    }

    // ---- the watch's buttons ----------------------------------------------------------------------

    @Test fun each_button_is_decoded_to_its_key() {
        val keys = listOf(0, 1, 3, 4, 5).map { MediaKey.of(Reports.mediaKey(button(it))!!.first) }
        assertEquals(listOf(MediaKey.PLAY, MediaKey.PAUSE, MediaKey.PREVIOUS, MediaKey.NEXT, MediaKey.VOLUME), keys)
        assertNull(MediaKey.of(2)) // no such button in Gadgetbridge's list
        assertNull(MediaKey.of(9))
    }

    @Test fun a_volume_button_carries_the_volume_the_watch_wants() {
        assertEquals(5 to 53, Reports.mediaKey(button(5, volume = 53)))
        assertEquals(1 to null, Reports.mediaKey(button(1)))
        assertNull(Reports.mediaKey(Command(Pb().uint(1, 18).uint(2, 2).build())))
    }

    @Test fun the_volume_steps_one_notch_towards_what_the_watch_asks() {
        assertEquals(1, volumeStep(53, 47))
        assertEquals(1, volumeStep(100, 47))
        assertEquals(-1, volumeStep(40, 47))
        assertEquals(-1, volumeStep(0, 47))
        // Already there: Gadgetbridge would lower it, so "up" at full volume turned it down.
        assertEquals(0, volumeStep(100, 100))
        assertEquals(0, volumeStep(0, 0))
        // No volume on the message is proto's 0: down, as in Gadgetbridge.
        assertEquals(-1, volumeStep(null, 47))
    }

    // ---- reading the player -----------------------------------------------------------------------

    @Test fun a_player_is_playing_paused_or_not_there() {
        assertEquals(WatchMusic.State.PLAYING, musicState(PlaybackState.STATE_PLAYING, hasMetadata = true))
        assertEquals(WatchMusic.State.PLAYING, musicState(PlaybackState.STATE_BUFFERING, hasMetadata = true))
        assertEquals(WatchMusic.State.PLAYING, musicState(PlaybackState.STATE_SKIPPING_TO_NEXT, hasMetadata = true))
        assertEquals(WatchMusic.State.PAUSED, musicState(PlaybackState.STATE_PAUSED, hasMetadata = true))
        assertEquals(WatchMusic.State.PAUSED, musicState(PlaybackState.STATE_STOPPED, hasMetadata = true))
        assertEquals(WatchMusic.State.NOTHING, musicState(PlaybackState.STATE_PLAYING, hasMetadata = false))
        assertEquals(WatchMusic.State.NOTHING, musicState(null, hasMetadata = true))
    }

    @Test fun the_watch_follows_the_player_thats_playing_else_the_first() {
        assertEquals(1, pickSession(listOf(PlaybackState.STATE_PAUSED, PlaybackState.STATE_PLAYING)))
        assertEquals(0, pickSession(listOf(PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED)))
        assertEquals(0, pickSession(listOf(null, PlaybackState.STATE_PAUSED)))
        assertNull(pickSession(emptyList()))
    }

    @Test fun the_position_is_where_the_track_is_now() {
        // Reported at 30 s, 4 s ago.
        assertEquals(34, positionNow(30_000, updatedAtMs = 100_000, speed = 1f, playing = true, nowMs = 104_000, durationS = 214))
        assertEquals(38, positionNow(30_000, updatedAtMs = 100_000, speed = 2f, playing = true, nowMs = 104_000, durationS = 214))
        assertEquals(30, positionNow(30_000, updatedAtMs = 100_000, speed = 1f, playing = false, nowMs = 104_000, durationS = 214))
        assertEquals(0, positionNow(PlaybackState.PLAYBACK_POSITION_UNKNOWN, 100_000, 1f, playing = true, nowMs = 104_000, durationS = 214))
        assertEquals(214, positionNow(212_000, updatedAtMs = 100_000, speed = 1f, playing = true, nowMs = 110_000, durationS = 214))
        assertEquals(40, positionNow(30_000, updatedAtMs = 100_000, speed = 1f, playing = true, nowMs = 110_000, durationS = 0))
    }

    // ---- when the watch is told again -------------------------------------------------------------

    @Test fun only_a_real_change_is_pushed() {
        assertTrue(musicChanged(null, playing, 0))
        // Ten seconds on, ten seconds further: the watch's own clock has that.
        assertFalse(musicChanged(playing, playing.copy(positionS = 75), 10_000))
        assertFalse(musicChanged(playing, playing.copy(positionS = 77), 10_000))
        // A seek.
        assertTrue(musicChanged(playing, playing.copy(positionS = 120), 10_000))
        assertTrue(musicChanged(playing, playing.copy(positionS = 65), 10_000))
        // Paused, the position stays put.
        val paused = playing.copy(state = WatchMusic.State.PAUSED)
        assertFalse(musicChanged(paused, paused, 60_000))
        assertTrue(musicChanged(paused, paused.copy(positionS = 0), 60_000))
        // Anything else.
        assertTrue(musicChanged(playing, paused.copy(positionS = 75), 10_000))
        assertTrue(musicChanged(playing, playing.copy(volume = 53), 0))
        assertTrue(musicChanged(playing, playing.copy(track = "Another Made-up Song", positionS = 0), 0))
        assertTrue(musicChanged(playing, WatchMusic(WatchMusic.State.NOTHING, 47), 0))
        assertFalse(musicChanged(WatchMusic(WatchMusic.State.NOTHING, 47), WatchMusic(WatchMusic.State.NOTHING, 47), 5_000))
        // Past the end the expected position stops at the end.
        assertFalse(musicChanged(playing, playing.copy(positionS = 214), 600_000))
    }

    @Test fun the_watchs_question_is_always_answered_and_a_push_goes_only_with_news() {
        val sent = ArrayList<WatchMusic>()
        val music = MusicSent()
        assertTrue(music.offer(playing, 1_000, asked = false) { sent += it })
        assertFalse(music.offer(playing.copy(positionS = 66), 2_000, asked = false) { sent += it })
        assertTrue(music.offer(playing.copy(positionS = 66), 2_000, asked = true) { sent += it })
        assertTrue(music.offer(playing.copy(volume = 53, positionS = 67), 3_000, asked = false) { sent += it })
        assertEquals(listOf(47, 47, 53), sent.map { it.volume })
    }
}
