package dev.trackerdice

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

class TrackerDiceApplication : Application() {
    private companion object {
        const val CHANNEL_ID = "connection"
        const val NOTIFICATION_ID = 1
    }

    /** One die connection, shared by the screen and the presence service. */
    val connection by lazy { DiceConnection(this) }

    private val bluetoothState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> connection.bluetoothChanged(on = true)
                BluetoothAdapter.STATE_TURNING_OFF -> connection.bluetoothChanged(on = false)
            }
        }
    }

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
        connection.onChange = ::updateNotification
        // Also clears a notification left behind when Android stopped the app.
        updateNotification()
    }

    /** Shows the current face, only while connected to a die that is not on the off face. */
    fun updateNotification() {
        val notifications = getSystemService(NotificationManager::class.java)
        val face = connection.lastKnownFace
        if (!connection.isReceiving || face == null || face == OFF_FACE) {
            notifications.cancel(NOTIFICATION_ID)
            return
        }
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_die_24)
            .setContentTitle(connection.faceNames[face] ?: getString(R.string.face_number, face))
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
        notifications.notify(NOTIFICATION_ID, notification)
    }
}
