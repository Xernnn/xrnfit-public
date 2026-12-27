/*
 * Incoming calls on the watch, after Gadgetbridge's PhoneCallReceiver, GBCallControlReceiver and
 * XiaomiNotificationService (AGPL-3.0, commit 3c30da0). A ringing phone shows the caller on the
 * watch (a notification with isCall, id 0, package "phone"); answering or the call ending takes it
 * away. From the watch, "reject" ends the call and "mute" turns the ringer to vibrate until the
 * call is over. Vibrate rather than silent: silent needs Do-not-disturb access, vibrate doesn't.
 */
package com.xern.xrnfit.watch

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.xern.xrnfit.watch.proto.WatchNotification

private const val TAG = "xrnfit-watch"

class CallWatcher(private val context: Context) {
    private var state = TelephonyManager.EXTRA_STATE_IDLE
    private var ringing = false
    private var savedRinger: Int? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) = onPhoneState(intent)
    }

    private var started = false

    /** Listens for calls, once, when the phone permission is granted; until then it's asked again when settings change. */
    @Synchronized
    fun start() {
        if (started || !granted(Manifest.permission.READ_PHONE_STATE)) return
        ContextCompat.registerReceiver(context, receiver, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        started = true
    }

    @Synchronized
    fun stop() {
        // Never registered without the phone permission: nothing to undo then.
        runCatching { context.unregisterReceiver(receiver) }.onFailure { Log.d(TAG, "calls weren't being followed") }
        started = false
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION") // EXTRA_INCOMING_NUMBER: still how a non-dialer app learns the number
    private fun onPhoneState(intent: Intent) {
        // With the call-log permission Android sends each change twice, once with the number; take that one.
        if (granted(Manifest.permission.READ_CALL_LOG) && !intent.hasExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)) return
        val now = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        if (now == state) return
        state = now
        when (now) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                ringing = true
                if (!WatchPrefs(context).calls) return
                val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
                val name = nameOf(number) ?: number.ifEmpty { "Call" }
                WatchBus.post(ToWatch.Notify(WatchNotification(0, "phone", "phone", name, number.ifEmpty { "?" }, watchTime(System.currentTimeMillis()), isCall = true)))
            }
            else -> {
                if (ringing) WatchBus.post(ToWatch.Dismiss(0, "phone", null))
                ringing = false
                if (now == TelephonyManager.EXTRA_STATE_IDLE) restoreRinger()
            }
        }
    }

    private fun nameOf(number: String): String? {
        if (number.isEmpty() || !granted(Manifest.permission.READ_CONTACTS)) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
    }

    /** The watch's "reject". */
    fun reject() {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) {
            Log.i(TAG, "can't reject: no permission")
            return
        }
        try {
            @Suppress("DEPRECATION")
            context.getSystemService(TelecomManager::class.java)?.endCall()
        } catch (e: SecurityException) {
            Log.i(TAG, "can't reject: ${e.message}")
        }
    }

    /** The watch's "mute": the ringer to vibrate until the call is over. */
    fun mute() {
        if (!ringing) return
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        try {
            savedRinger = audio.ringerMode
            audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        } catch (e: SecurityException) {
            savedRinger = null
            Log.i(TAG, "can't mute: ${e.message}")
        }
    }

    private fun restoreRinger() {
        val mode = savedRinger ?: return
        savedRinger = null
        runCatching { context.getSystemService(AudioManager::class.java)?.ringerMode = mode }
            .onFailure { Log.w(TAG, "can't put the ringer back: ${it.javaClass.simpleName}") }
    }

    companion object {
        val PERMISSIONS = arrayOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.ANSWER_PHONE_CALLS,
        )

        fun allowed(context: Context): Boolean = PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }
}
