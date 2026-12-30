package dev.trackerdice

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Handler
import android.os.ParcelUuid
import android.os.SystemClock
import java.util.UUID

internal val DIE_SERVICE_UUID: UUID = UUID.fromString("6a7b0001-c77a-4b99-8453-dd32b5045f35")
private const val ACTION_DIE_SEEN = "dev.trackerdice.DIE_SEEN"
private const val ACTION_CHECK_WATCH = "dev.trackerdice.CHECK_WATCH"

/**
 * Stays connected without a notification: a scan run by Android wakes the app when the die is near,
 * and companion device support keeps the app running while the die is connected.
 */
@Suppress("DEPRECATION") // The replacements need a newer Android than 12.
internal class DiePresence(private val context: Context) {
    // Null on devices without companion device support.
    private val manager = context.getSystemService(CompanionDeviceManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun isAllowed(address: String): Boolean = associatedAddress(address) != null

    /** Returns false while the user has not allowed it for this die, see [associate]. */
    fun watch(address: String): Boolean {
        val associated = associatedAddress(address) ?: return false
        manager?.startObservingDevicePresence(associated)
        startScan()
        // Turning Bluetooth off ends the scan, also while the app is not running to notice.
        alarms.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
            AlarmManager.INTERVAL_FIFTEEN_MINUTES,
            checkIntent(),
        )
        return true
    }

    @SuppressLint("MissingPermission") // scanner() checks it.
    fun stopWatching(address: String) {
        alarms.cancel(checkIntent())
        scanner()?.stopScan(seenIntent())
        associatedAddress(address)?.let { manager?.stopObservingDevicePresence(it) }
    }

    fun forget(address: String) {
        associatedAddress(address)?.let { manager?.disassociate(it) }
    }

    /** Asks the user, once per die, to let Android watch for it. */
    fun associate(address: String, handler: Handler, confirm: (IntentSender) -> Unit, failed: () -> Unit) {
        val request = AssociationRequest.Builder()
            // A paired die is found by its address, also while it is connected and not advertising.
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(address).build())
            .setSingleDevice(true)
            .build()
        val callback = object : CompanionDeviceManager.Callback() {
            @Deprecated("Android 12 only calls this one.")
            override fun onDeviceFound(intentSender: IntentSender) = confirm(intentSender)

            override fun onFailure(error: CharSequence?) = failed()
        }
        manager?.associate(request, callback, handler) ?: failed()
    }

    private fun associatedAddress(address: String): String? =
        manager?.associations?.firstOrNull { it.equals(address, ignoreCase = true) }

    // Null while Bluetooth is off, or without the permission to scan.
    private fun scanner(): BluetoothLeScanner? =
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        } else {
            null
        }

    /** Android keeps this scan going, also when it has stopped the app. */
    @SuppressLint("MissingPermission") // scanner() checks it.
    private fun startScan() {
        val scanner = scanner() ?: return
        val intent = seenIntent()
        scanner.stopScan(intent)
        scanner.startScan(
            // Not by address: companion presence does that, and it missed the die's random one.
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(DIE_SERVICE_UUID)).build()),
            ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                // Once each time the die appears, not for every advertisement.
                .setCallbackType(
                    ScanSettings.CALLBACK_TYPE_FIRST_MATCH or ScanSettings.CALLBACK_TYPE_MATCH_LOST,
                )
                .build(),
            intent,
        )
    }

    // Android adds the scan results to this one, so it has to be mutable.
    private fun seenIntent() = wakeIntent(ACTION_DIE_SEEN, PendingIntent.FLAG_MUTABLE)

    private fun checkIntent() = wakeIntent(ACTION_CHECK_WATCH, PendingIntent.FLAG_IMMUTABLE)

    private fun wakeIntent(action: String, mutability: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, DieWakeReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or mutability,
    )
}

/** Connects when the die is seen, and restores the watch after a restart or update. */
class DieWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connection = (context.applicationContext as TrackerDiceApplication).connection
        connection.resume()
        // Restarting the scan from its own result would report the die again.
        if (intent.action != ACTION_DIE_SEEN) connection.watchForDie()
    }
}

/** Android binds this while the die is connected, which keeps the app running without a notification. */
class DicePresenceService : CompanionDeviceService() {
    private val connection get() = (application as TrackerDiceApplication).connection

    override fun onCreate() {
        super.onCreate()
        connection.resume()
    }

    // Android 12 requires both of these to be overridden.
    @Deprecated("Later versions forward to this.")
    override fun onDeviceAppeared(address: String) = connection.resume()

    @Deprecated("Later versions forward to this.")
    override fun onDeviceDisappeared(address: String) = Unit
}
