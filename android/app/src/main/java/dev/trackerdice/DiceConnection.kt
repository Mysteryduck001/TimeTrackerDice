package dev.trackerdice

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.UUID

data class FoundDie(val device: BluetoothDevice, val label: String)

class DiceConnection(
    private val context: Context,
    private val eventStore: DiceEventStore = DiceEventStore(context),
) {
    private companion object {
        const val PREFERENCES_NAME = "dice-connection"
        const val PREFERENCE_KNOWN_ADDRESS = "known-device-address"
        const val PREFERENCE_AUTO_CONNECT = "auto-connect"
        const val PREFERENCE_BATTERY_LEVEL = "battery-level"
        const val RECONNECT_DELAY_MS = 5_000L
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val PAIRING_POLL_MS = 500L
        const val TURN_SETTLE_MILLIS = 3_000L
        const val TERMINAL_MAX_CHARS = 20_000
        // What fits in one Bluetooth message without negotiating a larger one.
        const val COMMAND_MAX_CHARS = 20
    }

    private val handler = Handler(Looper.getMainLooper())
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val serviceUuid = DIE_SERVICE_UUID
    private val eventUuid = UUID.fromString("6a7b0002-c77a-4b99-8453-dd32b5045f35")
    private val ackUuid = UUID.fromString("6a7b0003-c77a-4b99-8453-dd32b5045f35")
    private val batteryServiceUuid = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val batteryLevelUuid = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    private val cccUuid = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    // Nordic UART Service: RX and TX are named from the die's point of view.
    private val terminalServiceUuid = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private val terminalRxUuid = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    private val terminalTxUuid = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    private val pendingAcks = ArrayDeque<Long>()
    private val pendingCommands = ArrayDeque<String>()
    private var scanCallback: ScanCallback? = null
    private var gatt: BluetoothGatt? = null
    private var notificationsReady = false
    private var writeInFlight = false
    private var terminalSubscribePending = false
    private var forgetSent = false
    private var autoReconnect = false
    private var scanTimeout: Runnable? = null
    private var reconnectRetry: Runnable? = null
    private var connectTimeout: Runnable? = null

    /** Set by the application, to keep the notification up to date. */
    var onChange: (() -> Unit)? = null
    val isReceiving: Boolean
        get() = notificationsReady
    private var statusText by mutableStateOf(context.getString(R.string.status_disconnected))
    var status: String
        get() = statusText
        private set(value) {
            statusText = value
            onChange?.invoke()
        }
    /** Whether to stay connected to the known die, also while the app is not visible. */
    var keepConnected by mutableStateOf(
        knownDeviceAddress() != null && preferences.getBoolean(PREFERENCE_AUTO_CONNECT, false),
    )
        private set
    private val presence = DiePresence(context)
    /** Whether Android wakes the app when the known die is near. */
    var backgroundAllowed by mutableStateOf(knownDeviceAddress()?.let(presence::isAllowed) == true)
        private set
    val devices = mutableStateListOf<FoundDie>()
    val recentEvents = mutableStateListOf<DiceEvent>()
    var lastKnownFace by mutableStateOf<Int?>(null)
        private set
    var pendingFace by mutableStateOf<Int?>(null)
        private set
    var turnSaveFailed by mutableStateOf(false)
        private set
    private var pendingTurnMillis = 0L
    private val recordTurn = Runnable { recordPendingTurn() }
    val faceNames = mutableStateMapOf<Int, String>()
    /** Only the faces whose color was chosen. */
    val faceColors = mutableStateMapOf<Int, Int>()
    var reportRevision by mutableIntStateOf(0)
        private set
    var faceNameError by mutableStateOf<String?>(null)
        private set
    var batteryPercent by mutableStateOf(
        preferences.getInt(PREFERENCE_BATTERY_LEVEL, -1).takeIf { it in 0..100 },
    )
        private set
    var canDisconnect by mutableStateOf(false)
        private set
    var canForget by mutableStateOf(knownDeviceAddress() != null)
        private set
    var terminalText by mutableStateOf("")
        private set
    var terminalReady by mutableStateOf(false)
        private set

    init {
        try {
            recentEvents.addAll(eventStore.recent())
            lastKnownFace = eventStore.latestRecordedFace()
            for (face in 1..12) {
                eventStore.faceName(face)?.let { faceNames[face] = it }
            }
            faceColors.putAll(eventStore.faceColors())
        } catch (error: SQLiteException) {
            status = context.getString(R.string.status_event_load_failed, error.message ?: "")
            faceNameError = context.getString(R.string.face_names_load_failed)
        }
    }

    fun saveFaceName(face: Int, input: String): Boolean {
        val name = input.trim().ifEmpty { null }
        return try {
            eventStore.setFaceName(face, name, System.currentTimeMillis())
            if (name == null) faceNames.remove(face) else faceNames[face] = name
            faceNameError = null
            true
        } catch (error: SQLiteException) {
            faceNameError = context.getString(R.string.face_name_save_failed)
            false
        }
    }

    fun saveFaceColor(face: Int, color: Int): Boolean =
        try {
            eventStore.setFaceColor(face, color)
            faceColors[face] = color
            faceNameError = null
            true
        } catch (error: SQLiteException) {
            faceNameError = context.getString(R.string.face_color_save_failed)
            false
        }

    internal fun reportData(startMillis: Long, endMillis: Long): Pair<List<DiceEvent>, List<ManualReportEntry>> =
        eventStore.reportEvents(startMillis, endMillis) to eventStore.manualEntries(startMillis, endMillis)

    internal fun saveManualEntry(startMillis: Long, endMillis: Long, face: Int?, customName: String?) {
        eventStore.saveManualEntry(startMillis, endMillis, face, customName)
        reportRevision++
    }

    internal fun deleteManualEntry(id: Long) {
        eventStore.deleteManualEntry(id)
        reportRevision++
    }

    internal fun deleteRecordedAction(sequence: Long) {
        eventStore.deleteRecordedAction(sequence)
        reportRevision++
        val events = eventStore.recent()
        recentEvents.clear()
        recentEvents.addAll(events)
    }

    internal fun editableBlock(segment: ReportSegment, now: Long): EditableReportBlock =
        eventStore.editableBlock(segment, now)

    internal fun editRecordedBlock(
        segment: ReportSegment,
        expected: EditableReportBlock,
        start: Long,
        end: Long,
        action: ReportAction,
        keepOngoing: Boolean,
        now: Long,
        expectedRevision: Int,
    ) {
        if (reportRevision != expectedRevision) throw SQLiteException("Report has changed")
        eventStore.editRecordedBlock(segment, expected, start, end, action, keepOngoing, now)
        reportRevision++
        val events = eventStore.recent()
        recentEvents.clear()
        recentEvents.addAll(events)
    }

    /** Records a face chosen in the app once the on-screen die has rested on it. */
    fun turnDie(face: Int) {
        cancelTurn()
        if (face == lastKnownFace) return
        pendingTurnMillis = System.currentTimeMillis()
        pendingFace = face
        handler.postDelayed(recordTurn, TURN_SETTLE_MILLIS)
    }

    fun cancelTurn() {
        handler.removeCallbacks(recordTurn)
        pendingFace = null
        turnSaveFailed = false
    }

    private fun recordPendingTurn() {
        val face = pendingFace ?: return
        handler.removeCallbacks(recordTurn)
        try {
            eventStore.saveAppEvent(face, pendingTurnMillis)
            reloadEvents()
        } catch (error: SQLiteException) {
            turnSaveFailed = true
        }
        pendingFace = null
    }

    private fun reloadEvents() {
        reportRevision++
        recentEvents.clear()
        recentEvents.addAll(eventStore.recent())
        lastKnownFace = eventStore.latestRecordedFace()
        onChange?.invoke()
    }

    fun permissionDenied() {
        status = context.getString(R.string.status_permissions_required)
    }

    private fun hasPermissions(): Boolean =
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun resume() {
        val knownAddress = knownDeviceAddress() ?: return
        if (!preferences.getBoolean(PREFERENCE_AUTO_CONNECT, false)) return
        autoReconnect = true
        if (!hasPermissions()) {
            status = context.getString(R.string.status_permissions_required)
            return
        }
        if (gatt == null && scanCallback == null) reconnect(knownAddress)
    }

    /** Only has an effect once the user has allowed it, see [allowBackground]. */
    fun watchForDie() {
        val address = knownDeviceAddress() ?: return
        if (keepConnected && hasPermissions()) backgroundAllowed = presence.watch(address)
    }

    /** Has [confirm] show Android's question whether the app may watch for the die. */
    fun allowBackground(confirm: (IntentSender) -> Unit) {
        val address = knownDeviceAddress() ?: return
        presence.associate(address, handler, confirm) {
            status = context.getString(R.string.status_background_failed)
        }
    }

    /** Waits for the known die without scanning; Android connects when it appears, screen off too. */
    @SuppressLint("MissingPermission")
    private fun reconnect(address: String) {
        cancelReconnectRetry()
        val bluetooth = adapter
        if (bluetooth == null || !bluetooth.isEnabled) {
            // The application resumes when Bluetooth is turned on.
            status = context.getString(R.string.status_waiting_for_die)
            return
        }
        // The die uses a random address, which matters if the phone is no longer paired with it.
        val device = if (Build.VERSION.SDK_INT >= 33) {
            bluetooth.getRemoteLeDevice(address, BluetoothDevice.ADDRESS_TYPE_RANDOM)
        } else {
            bluetooth.getRemoteDevice(address)
        }
        connect(FoundDie(device, address), automatically = true)
    }

    fun bluetoothChanged(on: Boolean) {
        if (on) {
            resume()
            watchForDie()
        } else if (keepConnected) {
            // Android does not always report the lost link.
            closeConnection()
            status = context.getString(R.string.status_waiting_for_die)
        }
    }

    fun scan() {
        if (knownDeviceAddress() != null && preferences.getBoolean(PREFERENCE_AUTO_CONNECT, false)) {
            resume()
            return
        }
        autoReconnect = false
        cancelReconnectRetry()
        stopScan()
        closeConnection()
        devices.clear()
        startScan()
    }

    @SuppressLint("MissingPermission")
    private fun startScan() {
        if (!hasPermissions()) {
            permissionDenied()
            return
        }
        val bluetooth = adapter
        val scanner = bluetooth?.bluetoothLeScanner
        if (bluetooth == null || !bluetooth.isEnabled || scanner == null) {
            status = context.getString(
                if (bluetooth == null) R.string.status_bluetooth_unavailable
                else if (!bluetooth.isEnabled) R.string.status_bluetooth_off
                else R.string.status_scan_unavailable,
            )
            return
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handler.post {
                    if (scanCallback !== this || !hasPermissions()) return@post
                    val device = result.device
                    if (devices.none { it.device.address == device.address }) {
                        val name = result.scanRecord?.deviceName ?: context.getString(R.string.app_name)
                        devices.add(FoundDie(device, "$name (${device.address})"))
                        status = context.getString(R.string.status_select_die)
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                handler.post {
                    if (scanCallback !== this) return@post
                    scanCallback = null
                    status = context.getString(R.string.status_scan_failed, errorCode)
                }
            }
        }
        scanCallback = callback
        status = context.getString(R.string.status_scanning)
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceUuid)).build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(listOf(filter), settings, callback)
        val timeout = Runnable {
            if (scanCallback === callback) {
                stopScan()
                status = context.getString(
                    if (devices.isEmpty()) R.string.status_no_die_found else R.string.status_select_die,
                )
            }
        }
        scanTimeout = timeout
        handler.postDelayed(timeout, 15_000)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun connect(found: FoundDie, automatically: Boolean = false) {
        if (!hasPermissions()) {
            permissionDenied()
            return
        }
        if (automatically) autoReconnect = true
        stopScan()
        closeConnection()
        devices.clear()
        status = context.getString(
            if (automatically) R.string.status_waiting_for_die else R.string.status_connecting,
        )
        val deviceAddress = found.device.address
        var verified = false
        var waitedForPairing = false
        var eventCharacteristicForConnection: BluetoothGattCharacteristic? = null
        var batteryCharacteristicForConnection: BluetoothGattCharacteristic? = null
        var batteryReadPending = false
        var batteryReadComplete = false
        // Gives up on a link that does not get as far as receiving events.
        val timeout = object : Runnable {
            @SuppressLint("MissingPermission")
            override fun run() {
                val pending = gatt ?: return
                if (verified) return
                // Pairing waits for the user; allow a full period again once it is done.
                if (hasConnectPermission() &&
                    (waitedForPairing || pending.device.bondState == BluetoothDevice.BOND_BONDING)
                ) {
                    waitedForPairing = false
                    handler.postDelayed(this, CONNECT_TIMEOUT_MS)
                } else {
                    handleLinkFailure(context.getString(R.string.status_connection_timeout))
                }
            }
        }
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(connection: BluetoothGatt, result: Int, newState: Int) {
                handler.post {
                    if (gatt !== connection) {
                        if (hasConnectPermission()) connection.close()
                        return@post
                    }
                    if (!hasPermissions()) {
                        closeConnection()
                        permissionDenied()
                    } else if (result != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                        handleLinkFailure(
                            if (result == BluetoothGatt.GATT_SUCCESS) {
                                context.getString(R.string.status_die_disconnected)
                            } else {
                                context.getString(R.string.status_connection_failed, result)
                            },
                        )
                    } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                        // Waiting for the die has no time limit; setting up the link does.
                        if (automatically) handler.postDelayed(timeout, CONNECT_TIMEOUT_MS)
                        status = context.getString(R.string.status_checking_service)
                        if (!connection.discoverServices()) {
                            handleLinkFailure(context.getString(R.string.status_check_service_failed))
                        }
                    }
                }
            }

            @SuppressLint("MissingPermission")
            @Suppress("DEPRECATION")
            override fun onServicesDiscovered(connection: BluetoothGatt, result: Int) {
                handler.post {
                    if (gatt !== connection) return@post
                    if (!hasPermissions()) {
                        closeConnection()
                        permissionDenied()
                        return@post
                    }
                    val service = connection.getService(serviceUuid)
                    if (result != BluetoothGatt.GATT_SUCCESS || service == null) {
                        handleLinkFailure(context.getString(R.string.status_service_not_found, result))
                        return@post
                    }
                    val eventCharacteristic = service.getCharacteristic(eventUuid)
                    val ackCharacteristic = service.getCharacteristic(ackUuid)
                    if (eventCharacteristic == null || ackCharacteristic == null ||
                        eventCharacteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0 ||
                        ackCharacteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0
                    ) {
                        handleLinkFailure(context.getString(R.string.status_event_characteristics_missing))
                        return@post
                    }
                    eventCharacteristicForConnection = eventCharacteristic
                    batteryCharacteristicForConnection = connection
                        .getService(batteryServiceUuid)
                        ?.getCharacteristic(batteryLevelUuid)
                    if (!connection.setCharacteristicNotification(eventCharacteristic, true)) {
                        handleLinkFailure(context.getString(R.string.status_notification_setup_failed))
                        return@post
                    }
                    // Listen already: the die remembers a bonded phone's subscription and may send at once.
                    connection.getService(terminalServiceUuid)?.getCharacteristic(terminalTxUuid)
                        ?.let { connection.setCharacteristicNotification(it, true) }
                    val batteryCharacteristic = batteryCharacteristicForConnection
                    if (batteryCharacteristic != null &&
                        batteryCharacteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0
                    ) {
                        batteryReadPending = true
                        if (connection.readCharacteristic(batteryCharacteristic)) return@post
                        batteryReadPending = false
                    }
                    configureBatteryNotifications(
                        connection,
                        eventCharacteristic,
                        batteryCharacteristicForConnection,
                    )
                }
            }

            @SuppressLint("MissingPermission")
            override fun onCharacteristicRead(
                connection: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                result: Int,
            ) {
                @Suppress("DEPRECATION")
                val value = characteristic.value?.copyOf() ?: byteArrayOf()
                handleBatteryRead(connection, characteristic.uuid, value, result)
            }

            override fun onCharacteristicRead(
                connection: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                result: Int,
            ) {
                handleBatteryRead(connection, characteristic.uuid, value.copyOf(), result)
            }

            @SuppressLint("MissingPermission")
            override fun onDescriptorWrite(
                connection: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                result: Int,
            ) {
                handler.post {
                    if (gatt !== connection || descriptor.uuid != cccUuid) return@post
                    if (!hasPermissions()) {
                        closeConnection()
                        permissionDenied()
                    } else if (descriptor.characteristic.uuid == batteryLevelUuid) {
                        val eventCharacteristic = eventCharacteristicForConnection
                        if (eventCharacteristic != null) {
                            enableEventNotifications(connection, eventCharacteristic)
                        }
                    } else if (descriptor.characteristic.uuid == eventUuid &&
                        result == BluetoothGatt.GATT_SUCCESS
                    ) {
                        notificationsReady = true
                        verified = true
                        autoReconnect = true
                        preferences.edit {
                            putString(PREFERENCE_KNOWN_ADDRESS, deviceAddress)
                            putBoolean(PREFERENCE_AUTO_CONNECT, true)
                        }
                        canForget = true
                        keepConnected = true
                        watchForDie()
                        status = context.getString(R.string.status_receiving_events)
                        terminalSubscribePending = true
                        sendNextWrite(connection)
                    } else if (descriptor.characteristic.uuid == eventUuid) {
                        handleLinkFailure(context.getString(R.string.status_notification_setup_failed))
                    } else if (descriptor.characteristic.uuid == terminalTxUuid) {
                        writeInFlight = false
                        if (result == BluetoothGatt.GATT_SUCCESS) {
                            terminalReady = true
                        } else {
                            appendTerminal(context.getString(R.string.terminal_unavailable))
                        }
                        sendNextWrite(connection)
                    }
                }
            }

            @Deprecated("Use the value-aware callback on Android 13 and later.")
            override fun onCharacteristicChanged(
                connection: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                @Suppress("DEPRECATION")
                val payload = characteristic.value?.copyOf() ?: return
                handleEventNotification(connection, characteristic.uuid, payload)
            }

            override fun onCharacteristicChanged(
                connection: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                handleEventNotification(connection, characteristic.uuid, value.copyOf())
            }

            override fun onCharacteristicWrite(
                connection: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                result: Int,
            ) {
                handler.post {
                    if (gatt !== connection) return@post
                    if (characteristic.uuid == terminalRxUuid) {
                        writeInFlight = false
                        if (result != BluetoothGatt.GATT_SUCCESS) {
                            forgetSent = false
                            appendTerminal(context.getString(R.string.terminal_send_failed))
                        }
                        sendNextWrite(connection)
                    } else if (characteristic.uuid == ackUuid) {
                        writeInFlight = false
                        if (result != BluetoothGatt.GATT_SUCCESS) {
                            status = context.getString(R.string.status_ack_failed, result)
                            // Without a waiting command this would only retry the failed one at once.
                            if (pendingCommands.isNotEmpty()) sendNextWrite(connection)
                        } else {
                            if (pendingAcks.isNotEmpty()) pendingAcks.removeFirst()
                            sendNextWrite(connection)
                        }
                    }
                }
            }

            private fun handleEventNotification(
                connection: BluetoothGatt,
                characteristicUuid: UUID,
                payload: ByteArray,
            ) {
                if (characteristicUuid == batteryLevelUuid) {
                    handler.post {
                        if (gatt === connection) updateBatteryLevel(payload)
                    }
                    return
                }
                if (characteristicUuid == terminalTxUuid) {
                    handler.post {
                        if (gatt === connection) appendTerminal(payload.toString(Charsets.UTF_8))
                    }
                    return
                }
                if (characteristicUuid != eventUuid) return
                handler.post {
                    if (gatt !== connection || !notificationsReady) return@post
                    val event = DiceEventDecoder.decode(payload, System.currentTimeMillis())
                    if (event == null) {
                        status = context.getString(R.string.status_invalid_event)
                        return@post
                    }
                    try {
                        eventStore.save(event)
                        // A newer change on the physical die replaces a turn still waiting in the app.
                        if (event.timestampMillis >= pendingTurnMillis) cancelTurn()
                        reloadEvents()
                    } catch (error: SQLiteException) {
                        status = context.getString(R.string.status_event_save_failed, error.message ?: "")
                        return@post
                    }
                    if (!pendingAcks.contains(event.sequence)) pendingAcks.addLast(event.sequence)
                    sendNextWrite(connection)
                }
            }

            private fun handleBatteryRead(
                connection: BluetoothGatt,
                characteristicUuid: UUID,
                value: ByteArray,
                result: Int,
            ) {
                if (characteristicUuid != batteryLevelUuid) return
                handler.post {
                    if (gatt !== connection || !batteryReadPending || batteryReadComplete) return@post
                    batteryReadPending = false
                    batteryReadComplete = true
                    if (result == BluetoothGatt.GATT_SUCCESS) updateBatteryLevel(value)
                    val eventCharacteristic = eventCharacteristicForConnection ?: return@post
                    configureBatteryNotifications(
                        connection,
                        eventCharacteristic,
                        batteryCharacteristicForConnection,
                    )
                }
            }

            private fun configureBatteryNotifications(
                connection: BluetoothGatt,
                eventCharacteristic: BluetoothGattCharacteristic,
                batteryCharacteristic: BluetoothGattCharacteristic?,
            ) {
                if (batteryCharacteristic == null ||
                    batteryCharacteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
                ) {
                    enableEventNotifications(connection, eventCharacteristic)
                    return
                }
                val descriptor = batteryCharacteristic.getDescriptor(cccUuid)
                if (descriptor == null ||
                    !connection.setCharacteristicNotification(batteryCharacteristic, true) ||
                    !writeDescriptor(connection, descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                ) {
                    enableEventNotifications(connection, eventCharacteristic)
                }
            }

            @SuppressLint("MissingPermission")
            private fun enableEventNotifications(
                connection: BluetoothGatt,
                eventCharacteristic: BluetoothGattCharacteristic,
            ) {
                // The die only accepts this once paired. Written earlier, Android drops its
                // own retry (seen on 14) and never calls back.
                if (connection.device.bondState != BluetoothDevice.BOND_BONDED) {
                    waitedForPairing = true
                    handler.postDelayed({
                        if (gatt === connection && hasConnectPermission()) {
                            enableEventNotifications(connection, eventCharacteristic)
                        }
                    }, PAIRING_POLL_MS)
                    return
                }
                val descriptor = eventCharacteristic.getDescriptor(cccUuid)
                if (descriptor == null ||
                    !writeDescriptor(connection, descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                ) {
                    handleLinkFailure(context.getString(R.string.status_notification_setup_failed))
                }
            }
        }
        connectTimeout = timeout
        gatt = found.device.connectGatt(
            context,
            automatically,
            callback,
            BluetoothDevice.TRANSPORT_LE,
            BluetoothDevice.PHY_LE_1M_MASK,
            handler,
        )
        canDisconnect = gatt != null
        if (gatt == null) {
            handleLinkFailure(context.getString(R.string.status_connection_start_failed))
        } else if (!automatically) {
            handler.postDelayed(timeout, CONNECT_TIMEOUT_MS)
        }
    }

    private fun disableAutoReconnect() {
        autoReconnect = false
        keepConnected = false
        preferences.edit {
            putBoolean(PREFERENCE_AUTO_CONNECT, false)
        }
        knownDeviceAddress()?.let(presence::stopWatching)
        cancelReconnectRetry()
    }

    fun disconnect() {
        disableAutoReconnect()
        stopScan()
        closeConnection()
        devices.clear()
        status = context.getString(R.string.status_die_disconnected)
    }

    /** Makes the die and this phone forget each other; only the phone's side when not connected. */
    fun forgetDie() {
        // The phone's side follows once the die has hung up.
        if (terminalReady) sendCommand("f") else forgetOnPhone()
    }

    private fun forgetOnPhone() {
        val address = knownDeviceAddress()
        disconnect()
        address?.let(presence::forget)
        backgroundAllowed = false
        preferences.edit { remove(PREFERENCE_KNOWN_ADDRESS) }
        canForget = false
        status = context.getString(
            if (address != null && removeBond(address)) R.string.status_die_forgotten
            else R.string.status_unpair_in_settings,
        )
    }

    /** Android has no public way to unpair before version 16, hence the reflection. */
    @SuppressLint("MissingPermission")
    private fun removeBond(address: String): Boolean {
        if (!hasConnectPermission()) return false
        val device = adapter?.getRemoteDevice(address) ?: return false
        if (device.bondState == BluetoothDevice.BOND_NONE) return true
        return try {
            BluetoothDevice::class.java.getMethod("removeBond").invoke(device) == true
        } catch (error: ReflectiveOperationException) {
            false
        }
    }

    /** The app left the screen. A die that connected before stays connected. */
    fun stop() {
        // Leaving the app must not lose a turn that is still waiting.
        recordPendingTurn()
        stopScan()
        devices.clear()
        if (keepConnected) return
        autoReconnect = false
        cancelReconnectRetry()
        closeConnection()
        status = context.getString(R.string.status_connection_closed)
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        scanTimeout?.let(handler::removeCallbacks)
        scanTimeout = null
        val callback = scanCallback ?: return
        scanCallback = null
        if (hasPermissions()) adapter?.bluetoothLeScanner?.stopScan(callback)
    }

    private fun handleLinkFailure(message: String) {
        // The die hanging up after "f" is expected: it has forgotten this phone.
        if (forgetSent) {
            forgetOnPhone()
            return
        }
        val wasReceiving = notificationsReady
        closeConnection()
        if (autoReconnect && preferences.getBoolean(PREFERENCE_AUTO_CONNECT, false)) {
            status = context.getString(R.string.status_waiting_for_die)
            // Wait for a lost die at once, as timers stall while the phone sleeps.
            if (wasReceiving) knownDeviceAddress()?.let(::reconnect) else scheduleReconnectRetry()
        } else {
            status = message
        }
    }

    private fun knownDeviceAddress(): String? =
        preferences.getString(PREFERENCE_KNOWN_ADDRESS, null)

    private fun scheduleReconnectRetry() {
        if (!autoReconnect || !preferences.getBoolean(PREFERENCE_AUTO_CONNECT, false)) return
        cancelReconnectRetry()
        val retry = Runnable {
            reconnectRetry = null
            if (autoReconnect) {
                knownDeviceAddress()?.let(::reconnect)
            }
        }
        reconnectRetry = retry
        handler.postDelayed(retry, RECONNECT_DELAY_MS)
    }

    private fun cancelReconnectRetry() {
        reconnectRetry?.let(handler::removeCallbacks)
        reconnectRetry = null
    }

    @SuppressLint("MissingPermission")
    private fun closeConnection() {
        val connection = gatt
        gatt = null
        connectTimeout?.let(handler::removeCallbacks)
        connectTimeout = null
        canDisconnect = false
        notificationsReady = false
        writeInFlight = false
        pendingAcks.clear()
        pendingCommands.clear()
        terminalSubscribePending = false
        forgetSent = false
        if (terminalReady) appendTerminal(context.getString(R.string.terminal_disconnected))
        terminalReady = false
        if (connection != null && hasConnectPermission()) {
            connection.disconnect()
            connection.close()
        }
    }

    /** Sends a command to the die's terminal. An empty one acts as Enter. */
    fun sendCommand(input: String) {
        val connection = gatt ?: return
        if (!terminalReady) return
        pendingCommands.addLast(input.trim().take(COMMAND_MAX_CHARS).ifEmpty { "\n" })
        sendNextWrite(connection)
    }

    private fun appendTerminal(text: String) {
        terminalText = (terminalText + text).takeLast(TERMINAL_MAX_CHARS)
    }

    /** Android allows one GATT write at a time, so they all take turns here. */
    private fun sendNextWrite(connection: BluetoothGatt) {
        if (!notificationsReady || writeInFlight || gatt !== connection) return
        if (!terminalSubscribePending && pendingCommands.isEmpty() && pendingAcks.isEmpty()) return
        if (!hasPermissions()) {
            permissionDenied()
            return
        }
        when {
            terminalSubscribePending -> subscribeTerminal(connection)
            pendingCommands.isNotEmpty() -> writeCommand(connection)
            else -> writeAck(connection)
        }
    }

    @SuppressLint("MissingPermission")
    private fun subscribeTerminal(connection: BluetoothGatt) {
        terminalSubscribePending = false
        val characteristic = connection.getService(terminalServiceUuid)?.getCharacteristic(terminalTxUuid)
        val descriptor = characteristic?.getDescriptor(cccUuid)
        if (descriptor != null &&
            writeDescriptor(connection, descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        ) {
            writeInFlight = true
        } else {
            appendTerminal(context.getString(R.string.terminal_unavailable))
            sendNextWrite(connection)
        }
    }

    private fun writeCommand(connection: BluetoothGatt) {
        val command = pendingCommands.removeFirst()
        val characteristic = connection.getService(terminalServiceUuid)?.getCharacteristic(terminalRxUuid)
        if (characteristic != null && writeCharacteristic(connection, characteristic, command.toByteArray())) {
            writeInFlight = true
            appendTerminal("> ${command.trim()}\n")
            // Reconnecting would try to pair this phone again, right after the die forgot it.
            if (command.startsWith("f", ignoreCase = true)) {
                forgetSent = true
                disableAutoReconnect()
            }
        } else {
            appendTerminal(context.getString(R.string.terminal_send_failed))
            sendNextWrite(connection)
        }
    }

    private fun writeAck(connection: BluetoothGatt) {
        val characteristic = connection.getService(serviceUuid)?.getCharacteristic(ackUuid)
        if (characteristic == null) {
            status = context.getString(R.string.status_ack_failed, -1)
            return
        }
        val value = ByteBuffer.allocate(4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(pendingAcks.first().toInt())
            .array()
        if (writeCharacteristic(connection, characteristic, value)) {
            writeInFlight = true
        } else {
            status = context.getString(R.string.status_ack_failed, -1)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristic(
        connection: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            connection.writeCharacteristic(
                characteristic,
                value,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            characteristic.value = value
            @Suppress("DEPRECATION")
            connection.writeCharacteristic(characteristic)
        }

    @SuppressLint("MissingPermission")
    private fun writeDescriptor(
        connection: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            connection.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            connection.writeDescriptor(descriptor)
        }

    private fun hasConnectPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun updateBatteryLevel(value: ByteArray) {
        val percent = BatteryLevelDecoder.decode(value)
        batteryPercent = percent
        preferences.edit {
            if (percent == null) {
                remove(PREFERENCE_BATTERY_LEVEL)
            } else {
                putInt(PREFERENCE_BATTERY_LEVEL, percent)
            }
        }
    }
}
