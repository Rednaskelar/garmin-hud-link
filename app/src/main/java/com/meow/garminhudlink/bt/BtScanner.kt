package com.meow.garminhudlink.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

data class BtDevice(val name: String?, val address: String, val bonded: Boolean)

/**
 * BT discovery + paired-device list with the Android 12+ permission split:
 * API 31+ needs BLUETOOTH_SCAN (+ BLUETOOTH_CONNECT for names);
 * API ≤ 30 needs ACCESS_FINE_LOCATION for discovery.
 */
class BtScanner(private val context: Context) {
    private var receiver: BroadcastReceiver? = null

    val adapter: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    @SuppressLint("MissingPermission")
    fun pairedDevices(): List<BtDevice> =
        adapter?.bondedDevices?.orEmpty()
            ?.map { BtDevice(runCatching { it.name }.getOrNull(), it.address, true) }
            ?: emptyList()

    @SuppressLint("MissingPermission")
    fun startScan(onDevice: (BtDevice) -> Unit, onFinished: () -> Unit): Boolean {
        // Discovery needs BLUETOOTH_SCAN on API 31+, ACCESS_FINE_LOCATION below (the
        // same gate the UI uses). Without it startDiscovery()/cancelDiscovery() throw
        // SecurityException; fail cleanly instead.
        if (!hasScanPermission(context)) return false
        val a = adapter ?: return false
        stopScan()
        val r = object : BroadcastReceiver() {
            @SuppressLint("MissingPermission")
            override fun onReceive(c: Context?, intent: Intent) {
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        @Suppress("DEPRECATION")
                        val d: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        d?.let { onDevice(BtDevice(runCatching { it.name }.getOrNull(), it.address, false)) }
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        // Discovery is over: unregister before notifying the caller, so a
                        // finished scan never leaks a registered receiver (field notes).
                        unregisterReceiver()
                        onFinished()
                    }
                }
            }
        }
        // ACTION_FOUND / ACTION_DISCOVERY_FINISHED are system broadcasts, exempt from the
        // Android 14+ receiver-export requirement; the 2-arg overload also works on API 24.
        try {
            context.registerReceiver(r, IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            })
        } catch (e: RuntimeException) {
            return false
        }
        receiver = r
        val started = runCatching { a.startDiscovery() }.getOrDefault(false)
        if (!started) {
            // Nothing will ever fire ACTION_DISCOVERY_FINISHED → clean up ourselves.
            unregisterReceiver()
            return false
        }
        return true
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        unregisterReceiver()
        // cancelDiscovery() requires the scan permission as well; guard it so stopping a
        // scan after a permission revocation can't throw (field notes). Lint cannot
        // see through hasScanPermission(), hence the annotation + runCatching belt.
        if (hasScanPermission(context)) {
            runCatching { adapter?.cancelDiscovery() }
        }
    }

    private fun unregisterReceiver() {
        receiver?.let { r -> runCatching { context.unregisterReceiver(r) } }
        receiver = null
    }

    companion object {
        fun hasScanPermission(context: Context): Boolean =
            scanPermissionCodes().all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }

        fun scanPermissionCodes(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(
                    android.Manifest.permission.BLUETOOTH_SCAN,
                    android.Manifest.permission.BLUETOOTH_CONNECT,
                )
            } else {
                arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
            }
    }
}