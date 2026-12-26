package dev.trackerdice

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.content.ContextCompat

class TrackerDiceApplication : Application() {
    /** One die connection, shared by the screen and the background service. */
    val connection by lazy { DiceConnection(this) }
}

/** Keeps the app, and with it the die connection, running while it is not visible. */
class DiceService : Service() {
    companion object {
        private const val CHANNEL_ID = "connection"
        private const val NOTIFICATION_ID = 1

        /** Android only allows this while the app is visible, or just after a restart or update. */
        fun start(context: Context) {
            // Without this permission Android refuses to run this kind of service.
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            context.startForegroundService(Intent(context, DiceService::class.java))
        }
    }

    private val connection get() = (application as TrackerDiceApplication).connection
    private val bluetoothState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> connection.bluetoothChanged(on = true)
                BluetoothAdapter.STATE_TURNING_OFF -> connection.bluetoothChanged(on = false)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        ContextCompat.registerReceiver(
            this,
            bluetoothState,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (error: IllegalStateException) {
            // Android may refuse when it restarts the service by itself.
            stopSelf()
            return START_NOT_STICKY
        } catch (error: SecurityException) {
            // The Bluetooth permission was taken away.
            stopSelf()
            return START_NOT_STICKY
        }
        connection.onChange = ::refresh
        connection.resume()
        refresh()
        return START_STICKY
    }

    override fun onDestroy() {
        connection.onChange = null
        unregisterReceiver(bluetoothState)
        super.onDestroy()
    }

    private fun refresh() {
        if (connection.keepConnected) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        } else {
            stopSelf()
        }
    }

    private fun notification(): Notification {
        val face = connection.lastKnownFace
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_die_24)
            .setContentTitle(
                if (face == null) getString(R.string.app_name)
                else connection.faceNames[face] ?: getString(R.string.face_number, face),
            )
            .setContentText(connection.status)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }
}

/** Resumes receiving after the phone restarts or the app is updated. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if ((context.applicationContext as TrackerDiceApplication).connection.keepConnected) {
            DiceService.start(context)
        }
    }
}
