package com.bluewink.android.parking

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.bluewink.android.model.PairedBluetoothDevice

object BluetoothParkingHelper {
    fun hasBluetoothPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasFineLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasAnyLocationPermission(context: Context): Boolean {
        return hasFineLocationPermission(context) || ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasBackgroundLocationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            hasAnyLocationPermission(context)
        }
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(context: Context): List<PairedBluetoothDevice> {
        if (!hasBluetoothPermission(context)) return emptyList()
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter ?: return emptyList()
        return runCatching {
            adapter.bondedDevices.orEmpty()
                .mapNotNull { device ->
                    val address = device.address ?: return@mapNotNull null
                    val name = device.name?.takeIf { it.isNotBlank() } ?: address
                    PairedBluetoothDevice(name = name, address = address)
                }
                .sortedWith(
                    compareByDescending<PairedBluetoothDevice> {
                        ParkingNavigationMath.matchesCarBluetoothDevice(
                            deviceName = it.name,
                            deviceAddress = null,
                            settings = com.bluewink.android.model.ParkingSettings(
                                autoParkEnabled = true,
                                autoMatchVehicleName = true,
                            ),
                        )
                    }.thenBy { it.name.lowercase() },
                )
        }.getOrDefault(emptyList())
    }
}
