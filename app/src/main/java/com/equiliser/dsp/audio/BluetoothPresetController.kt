package com.equiliser.dsp.audio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.model.BluetoothDeviceBinding
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PairedBluetoothDeviceItem

/**
 * Coordinates Bluetooth MAC / name binding discovery and ACL/A2DP connect/disconnect handling.
 */
object BluetoothPresetController {

    private const val ANONYMIZED_BT_MAC = "02:00:00:00:00:00"

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun queryPairedDevices(
        context: Context,
        currentOutput: ConnectedAudioOutput
    ): List<PairedBluetoothDeviceItem> {
        val items = LinkedHashMap<String, PairedBluetoothDeviceItem>()
        val activeAddress = currentOutput.bluetoothAddress?.uppercase()
        val activeRawName = currentOutput.rawProductName.trim()

        if (hasBluetoothConnectPermission(context)) {
            runCatching {
                val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter: BluetoothAdapter? = bm?.adapter
                adapter?.bondedDevices?.forEach { dev ->
                    val addr = dev.address?.takeIf { it.isNotBlank() } ?: return@forEach
                    val name = dev.name?.takeIf { it.isNotBlank() } ?: addr
                    val isConn = (activeAddress != null && addr.equals(activeAddress, ignoreCase = true)) ||
                        (currentOutput.profile == OutputDeviceProfile.BLUETOOTH &&
                            activeRawName.isNotBlank() &&
                            name.equals(activeRawName, ignoreCase = true))
                    items[addr.uppercase()] = PairedBluetoothDeviceItem(
                        address = addr,
                        name = name,
                        isConnected = isConn
                    )
                }
            }
        }

        if (currentOutput.profile == OutputDeviceProfile.BLUETOOTH) {
            val fallbackName = activeRawName.ifBlank { currentOutput.deviceName.removePrefix("Bluetooth • ").trim() }
            val fallbackAddr = currentOutput.bluetoothAddress
                ?.takeIf { it.isNotBlank() }
                ?: "NAME:${fallbackName.lowercase()}"
            val alreadyListed = items.values.any {
                it.isConnected ||
                    (fallbackName.isNotBlank() && it.name.equals(fallbackName, ignoreCase = true))
            }
            if (!alreadyListed && fallbackName.isNotBlank()) {
                items[fallbackAddr.uppercase()] = PairedBluetoothDeviceItem(
                    address = fallbackAddr,
                    name = fallbackName,
                    isConnected = true
                )
            }
        }

        return items.values.sortedWith(
            compareByDescending<PairedBluetoothDeviceItem> { it.isConnected }
                .thenBy { it.name.lowercase() }
        )
    }

    fun findMatchingBinding(
        bindings: List<BluetoothDeviceBinding>,
        address: String?,
        deviceName: String?
    ): BluetoothDeviceBinding? {
        val enabled = bindings.filter { it.enabled }
        if (enabled.isEmpty()) return null

        val cleanAddr = address?.trim()?.takeIf {
            it.isNotBlank() && !it.equals(ANONYMIZED_BT_MAC, ignoreCase = true) && !it.startsWith("NAME:")
        }
        if (cleanAddr != null) {
            enabled.firstOrNull { it.address.equals(cleanAddr, ignoreCase = true) }?.let { return it }
        }

        val cleanName = deviceName
            ?.removePrefix("Bluetooth • ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return null

        return enabled.firstOrNull { binding ->
            val boundName = binding.deviceName.trim()
            boundName.isNotBlank() && (
                boundName.equals(cleanName, ignoreCase = true) ||
                    cleanName.contains(boundName, ignoreCase = true) ||
                    boundName.contains(cleanName, ignoreCase = true)
                )
        }
    }

    @SuppressLint("MissingPermission")
    fun handleBluetoothIntent(context: Context, intent: Intent, app: EquiliserApp) {
        val action = intent.action ?: return
        val device: BluetoothDevice? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
        }.getOrNull()

        val address = runCatching { device?.address }.getOrNull()
        val name = if (hasBluetoothConnectPermission(context)) {
            runCatching { device?.name }.getOrNull()
        } else {
            null
        }

        when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                app.onBluetoothDeviceConnected(address, name)
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                app.onBluetoothDeviceDisconnected(address, name)
            }
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    app.onBluetoothDeviceConnected(address, name)
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    app.onBluetoothDeviceDisconnected(address, name)
                }
            }
        }
    }
}
