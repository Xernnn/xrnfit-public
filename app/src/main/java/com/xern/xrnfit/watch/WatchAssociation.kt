package com.xern.xrnfit.watch

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.util.Log

/**
 * The watch as a companion device of xrnfit's, as the scale is ([com.xern.xrnfit.scale.Pairing]).
 *
 * Without it nothing brought the watch's service back once HyperOS had killed it but the hourly
 * job, which gives up after four tries ([Revival]). With it Android tells xrnfit when the watch
 * comes near (its Bluetooth connects to the phone) by binding [com.xern.xrnfit.DevicePresence],
 * which starts the service or has it try at once; and a companion app may start its service from
 * the background. Making it takes one system dialog, offered on the Devices tab until it's made. The
 * request names the watch's address and asks for one device, so Android finds it among the phone's
 * paired devices without scanning, and xrnfit needs no permission for it.
 */
object WatchAssociation {
    private const val TAG = "xrnfit-watch"

    private fun cdm(context: Context) = context.getSystemService(CompanionDeviceManager::class.java)

    private fun associated(context: Context): List<String> =
        runCatching { cdm(context).myAssociations.mapNotNull { it.deviceMacAddress?.toString() } }
            .onFailure { Log.w(TAG, "can't list the associations: ${it.javaClass.simpleName}") }
            .getOrDefault(emptyList())

    /** Whether the Devices tab offers the association: a watch set up and not associated. */
    fun offered(context: Context): Boolean {
        val prefs = WatchPrefs(context)
        return offerAssociation(prefs.ready, isAssociated(associated(context), prefs.address))
    }

    fun start(context: Context, onPending: (IntentSender) -> Unit, onDone: () -> Unit, onFailed: (String) -> Unit) {
        val address = WatchPrefs(context).address ?: return onFailed("No watch")
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(address).build())
            .setSingleDevice(true)
            .build()
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = onPending(intentSender)

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                observe(context, address)
                onDone()
            }

            override fun onFailure(error: CharSequence?) = onFailed(error?.toString() ?: "Didn't finish")
        }
        // Android refuses here rather than through onFailure (a missing manifest feature, say).
        try {
            cdm(context).associate(request, context.mainExecutor, callback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "association refused: ${e.message}")
            onFailed("Android wouldn't start it")
        }
    }

    /** Asks Android to say when the watch is near; kept across restarts once made. */
    @Suppress("DEPRECATION") // the request-object form is Android 16's; this one works on 14 to 17
    private fun observe(context: Context, address: String) {
        runCatching { cdm(context).startObservingDevicePresence(address) }
            .onFailure { Log.w(TAG, "can't watch for the watch: ${it.javaClass.simpleName}") }
    }

    /** Forget watch: its association goes too, so Android stops waking xrnfit for it. */
    @Suppress("DEPRECATION")
    fun forget(context: Context, address: String) {
        val cdm = runCatching { cdm(context) }.getOrNull() ?: return
        val ours = runCatching { cdm.myAssociations }.getOrDefault(emptyList()).filter { sameAddress(it.deviceMacAddress?.toString(), address) }
        for (info in ours) {
            runCatching { cdm.stopObservingDevicePresence(address) }.onFailure { Log.i(TAG, "wasn't watching for it: ${it.javaClass.simpleName}") }
            runCatching { cdm.disassociate(info.id) }.onFailure { Log.w(TAG, "can't end the association: ${it.javaClass.simpleName}") }
        }
    }
}

/** Two Bluetooth addresses the same, whichever case each is written in. */
internal fun sameAddress(a: String?, b: String?): Boolean = a != null && b != null && a.equals(b, ignoreCase = true)

/** Whether one of [associated] is [address]'s. */
internal fun isAssociated(associated: List<String>, address: String?): Boolean = associated.any { sameAddress(it, address) }

/** The Devices tab's row for the association: only for a watch set up and not yet associated. */
internal fun offerAssociation(ready: Boolean, associated: Boolean): Boolean = ready && !associated

/** Which of xrnfit's devices came near. */
enum class Near { WATCH, SCALE }

/** The device at [address], the watch's or the scale's; null for an association left from another. */
fun nearDevice(address: String?, watch: String?, scale: String?): Near? = when {
    sameAddress(address, watch) -> Near.WATCH
    sameAddress(address, scale) -> Near.SCALE
    else -> null
}

/** The associations Forget scale ends: every one but the watch's. */
internal fun <T> notTheWatch(associations: List<T>, address: (T) -> String?, watch: String?): List<T> =
    associations.filterNot { sameAddress(address(it), watch) }
