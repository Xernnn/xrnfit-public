package com.xern.xrnfit.scale

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.util.Log
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "xrnfit-scale"
private const val OP_TIMEOUT_MS = 10_000L
private const val CONNECT_TIMEOUT_MS = 35_000L

/** What the GATT callbacks say, in order. Bluetooth answers on its own thread; this hands it over. */
private sealed interface Gatt {
    data class State(val connected: Boolean) : Gatt
    data object Discovered : Gatt
    data object Written : Gatt
    class Frame(val bytes: ByteArray) : Gatt
}

class ScaleGone(message: String) : Exception(message)

/**
 * One connection to the scale: connect, subscribe, then answer its frames through [QnSession] until
 * it says the weighing is done. Every GATT step waits for its callback before the next one, since
 * Android drops a second request sent before the first has finished.
 */
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT is checked before a link is made
class ScaleLink(
    private val context: Context,
    private val device: BluetoothDevice,
    profile: ScaleProfile?,
    private val onLive: (Double) -> Unit,
) {
    private val ops = Channel<Gatt>(Channel.UNLIMITED)
    private val frames = Channel<ByteArray>(Channel.UNLIMITED)
    private val session = QnSession(profile)

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val up = status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED
            ops.trySend(Gatt.State(up))
            if (!up) frames.close()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            ops.trySend(Gatt.Discovered)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            ops.trySend(Gatt.Written)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            ops.trySend(Gatt.Written)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            frames.trySend(value.copyOf())
        }
    }

    private suspend inline fun <reified T : Gatt> await(timeoutMs: Long = OP_TIMEOUT_MS): T = withTimeout(timeoutMs) {
        var found: T? = null
        while (found == null) {
            val next = ops.receive()
            if (next is T) {
                found = next
            } else if (next is Gatt.State && !next.connected) {
                throw ScaleGone("The scale went away")
            }
        }
        found
    }

    /** The weighing, or the settled weight if the scale went quiet first, or null for neither. */
    suspend fun weigh(timeoutMs: Long): Reading? {
        // Deprecated in 17 for connectGatt(BluetoothGattConnectionSettings, …), which 14 to 16 don't have.
        @Suppress("DEPRECATION")
        val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw ScaleGone("Bluetooth is off")
        try {
            return withTimeoutOrNull(timeoutMs) { talk(gatt) } ?: session.fallback()
        } catch (e: ScaleGone) {
            Log.i(TAG, "link ended: ${e.message}")
            return session.fallback()
        } catch (e: TimeoutCancellationException) {
            Log.i(TAG, "a step timed out")
            return session.fallback()
        } finally {
            gatt.disconnect()
            gatt.close()
        }
    }

    private suspend fun talk(gatt: BluetoothGatt): Reading? {
        // Android gives up on a direct connection after about 30 seconds of not finding the scale.
        if (!await<Gatt.State>(CONNECT_TIMEOUT_MS).connected) throw ScaleGone("Couldn't connect")
        if (!gatt.discoverServices()) throw ScaleGone("Couldn't look at the scale")
        await<Gatt.Discovered>()
        val chars = gatt.services.flatMap { it.characteristics }.associateBy { it.uuid }
        for (uuid in QnUuids.NOTIFY) {
            val char = chars[uuid] ?: continue
            gatt.setCharacteristicNotification(char, true)
            val cccd = char.getDescriptor(QnUuids.CCCD) ?: continue
            val value = if (char.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            if (gatt.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS) await<Gatt.Written>()
        }
        if (chars.keys.none { it in QnUuids.NOTIFY }) throw ScaleGone("That isn't a QN scale")
        for (frame in frames) {
            for (event in session.onFrame(frame)) {
                when (event) {
                    is QnEvent.Write -> write(gatt, chars, event)
                    is QnEvent.Live -> onLive(event.kg)
                    is QnEvent.Done -> return event.reading
                }
            }
        }
        return session.fallback()
    }

    private suspend fun write(gatt: BluetoothGatt, chars: Map<java.util.UUID, BluetoothGattCharacteristic>, event: QnEvent.Write) {
        // A "type 2" scale takes everything on FFF2; a "type 1" has a characteristic for each.
        val char = chars[QnUuids.T2_SHARED]
            ?: chars[if (event.target == Target.TIME) QnUuids.T1_TIME else QnUuids.T1_CONFIG]
            ?: return
        val type = if (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        if (gatt.writeCharacteristic(char, event.bytes, type) == BluetoothStatusCodes.SUCCESS) await<Gatt.Written>()
    }
}
