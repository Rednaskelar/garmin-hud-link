package com.meow.garminhudlink.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.meow.garminhudlink.hud.HudSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Thin RFCOMM/SPP writer for the HUD — replaces Garminuino's akexorcist BluetoothSPP
 * library (which is pre-Android-12 and declares only legacy BT permissions).
 *
 * One connection at a time, no auto-reconnect yet (M2 adds the retry loop + saved device).
 * Caller must hold BLUETOOTH_CONNECT on API 31+.
 */
class BtHudSink(private val device: BluetoothDevice, override val label: String = "BT") : HudSink {
    private var socket: BluetoothSocket? = null

    @SuppressLint("MissingPermission")
    suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            close()
            val s: BluetoothSocket = try {
                device.createRfcommSocketToServiceRecord(SPP_UUID)
            } catch (e: Exception) {
                device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
            }
            // A failed connect() leaves the RFCOMM socket allocated (and the remote
            // device may still see a pending/aborted SPP link). Close it before
            // reporting the failure so retries start from a clean state.
            try {
                s.connect()
                socket = s
            } catch (t: Throwable) {
                runCatching { s.close() }
                throw t
            }
        }
    }

    override suspend fun write(packet: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val s = socket ?: return@withContext false
        try {
            s.outputStream.write(packet)
            s.outputStream.flush()
            true
        } catch (e: CancellationException) {
            // A cancelled keep-alive/cat/greeting write is not a link failure: let
            // cancellation unwind instead of turning it into onLinkLost()/reconnect.
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }

    companion object {
        /** Standard Serial Port Profile UUID. */
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
