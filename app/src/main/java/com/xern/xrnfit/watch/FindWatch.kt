package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Commands

/**
 * "Find watch": the watch buzzes from Find until Stop, on the phone or on the watch itself, after
 * Gadgetbridge's XiaomiSystemService (AGPL-3.0, commit 73640f9, CMD_FIND_WATCH). [show] hears
 * whether it buzzes, for the Watch page.
 */
internal class FindWatch(private val show: (Boolean) -> Unit) {
    private var finding = false

    /** The link went while it buzzed: whether the watch stopped can't be known, so the next link says stop first. */
    private var owed = false

    @Synchronized
    fun set(on: Boolean, send: (ByteArray) -> Unit) {
        if (on == finding) return
        send(Commands.findWatch(on))
        now(on)
    }

    /** Stopped on the watch. */
    @Synchronized
    fun found() {
        if (finding) now(false)
    }

    @Synchronized
    fun linkEnded() {
        if (!finding) return
        owed = true
        now(false)
    }

    @Synchronized
    fun linked(send: (ByteArray) -> Unit) {
        if (!owed) return
        send(Commands.findWatch(false))
        owed = false
    }

    private fun now(on: Boolean) {
        finding = on
        show(on)
    }
}
