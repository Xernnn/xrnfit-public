package com.xern.xrnfit.scale

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.util.Log
import com.xern.xrnfit.watch.WatchAssociation
import com.xern.xrnfit.watch.WatchPrefs
import com.xern.xrnfit.watch.isAssociated
import com.xern.xrnfit.watch.notTheWatch
import java.util.Locale
import java.util.regex.Pattern

/**
 * Pairing through Android's companion-device dialog. It finds the scale itself, so xrnfit never
 * scans and needs no location permission, and pairing is what lets Android wake xrnfit when the
 * scale lights up.
 */
object Pairing {
    private const val TAG = "xrnfit-scale"
    private val NAMES: Pattern = Pattern.compile("QN-Scale|Renpho.*")

    private fun cdm(context: Context) = context.getSystemService(CompanionDeviceManager::class.java)

    fun start(context: Context, onPending: (IntentSender) -> Unit, onPaired: (String) -> Unit, onFailed: (String) -> Unit) {
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothLeDeviceFilter.Builder().setNamePattern(NAMES).build())
            .setSingleDevice(true)
            .build()
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = onPending(intentSender)

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                val address = associationInfo.deviceMacAddress?.toString()?.uppercase(Locale.ROOT)
                if (address == null) return onFailed("The scale gave no address")
                ScalePrefs(context).address = address
                observe(context, address)
                onPaired(address)
            }

            override fun onFailure(error: CharSequence?) = onFailed(error?.toString() ?: "Pairing didn't finish")
        }
        // Android refuses here rather than through onFailure (e.g. a missing manifest feature); say
        // so on the page instead of letting it close the app.
        try {
            cdm(context).associate(request, context.mainExecutor, callback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "pairing refused: ${e.message}")
            onFailed("Android wouldn't start pairing: ${e.message}")
        }
    }

    /** Asks Android to say when the scale is near; survives restarts once made. */
    @Suppress("DEPRECATION") // the request-object form is Android 16's
    fun observe(context: Context, address: String) {
        runCatching { cdm(context).startObservingDevicePresence(address) }
            .onFailure { Log.w(TAG, "can't watch for the scale: ${it.javaClass.simpleName}") }
    }

    fun paired(context: Context): Boolean =
        isAssociated(cdm(context).myAssociations.mapNotNull { it.deviceMacAddress?.toString() }, ScalePrefs(context).address)

    /** Every association but the watch's ([WatchAssociation]), which Forget scale used to end too. */
    @Suppress("DEPRECATION")
    fun forget(context: Context) {
        val cdm = cdm(context)
        for (info in notTheWatch(cdm.myAssociations, { it.deviceMacAddress?.toString() }, WatchPrefs(context).address)) {
            info.deviceMacAddress?.let { runCatching { cdm.stopObservingDevicePresence(it.toString().uppercase(Locale.ROOT)) } }
            runCatching { cdm.disassociate(info.id) }
        }
        ScalePrefs(context).address = null
    }
}
