package dev.trackerdice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

private enum class Page { HOME, CONNECTION, RENAME_FACES, REPORT, TERMINAL }

class MainActivity : ComponentActivity() {
    private lateinit var connection: DiceConnection

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        connection = (application as TrackerDiceApplication).connection
        enableEdgeToEdge()
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            var page by rememberSaveable { mutableStateOf(Page.HOME) }
            BackHandler(enabled = page != Page.HOME) {
                page = Page.HOME
            }
            BackgroundReceiving(connection)

            MaterialTheme(colorScheme = colors) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    when (page) {
                        Page.CONNECTION -> ConnectionSettingsPage(
                            connection = connection,
                            onBack = { page = Page.HOME },
                        )
                        Page.RENAME_FACES -> RenameFacesPage(
                            connection = connection,
                            onBack = { page = Page.HOME },
                        )
                        Page.REPORT -> ReportPage(
                            connection = connection,
                            onBack = { page = Page.HOME },
                        )
                        Page.TERMINAL -> TerminalPage(
                            connection = connection,
                            onBack = { page = Page.HOME },
                        )
                        Page.HOME -> FaceEventsPage(
                            connection = connection,
                            onOpenConnection = { page = Page.CONNECTION },
                            onRenameFaces = { page = Page.RENAME_FACES },
                            onOpenReport = { page = Page.REPORT },
                            onOpenTerminal = { page = Page.TERMINAL },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        connection.resume()
        connection.watchForDie()
    }

    override fun onStop() {
        connection.stop()
        super.onStop()
    }
}

/** Asks for what a die to stay connected to needs: notifications, and watching for it. */
@Composable
private fun BackgroundReceiving(connection: DiceConnection) {
    val context = LocalContext.current
    val allowBackground = rememberBackgroundRequest(connection)
    var asked by rememberSaveable { mutableStateOf(false) }
    // One question at a time: Android's about the die follows the one about notifications.
    val askToWatch = {
        if (!connection.backgroundAllowed) allowBackground()
    }
    val notificationRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // Shows the notification that was held back.
        (context.applicationContext as TrackerDiceApplication).updateNotification()
        askToWatch()
    }
    LaunchedEffect(connection.keepConnected) {
        if (!connection.keepConnected) {
            // Ask again for the next die.
            asked = false
            return@LaunchedEffect
        }
        if (asked) return@LaunchedEffect
        asked = true
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askToWatch()
        }
    }
}

/** Returns what asks the user to let Android watch for the die. */
@Composable
private fun rememberBackgroundRequest(connection: DiceConnection): () -> Unit {
    val confirmation = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) {
        connection.watchForDie()
    }
    return {
        connection.allowBackground { confirmation.launch(IntentSenderRequest.Builder(it).build()) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FaceEventsPage(
    connection: DiceConnection,
    onOpenConnection: () -> Unit,
    onRenameFaces: () -> Unit,
    onOpenReport: () -> Unit,
    onOpenTerminal: () -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(top = 36.dp, bottom = 16.dp),
    ) {
        // The die gets the space the face list leaves, but never less than 250dp; then the list scrolls.
        val faceListMaxHeight = (maxHeight - 250.dp - 48.dp).coerceAtLeast(0.dp)
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                HomeDie(
                    face = connection.pendingFace ?: connection.lastKnownFace,
                    modifier = Modifier.fillMaxSize(),
                    onTurnStart = connection::cancelTurn,
                    onTurned = connection::turnDie,
                )
                val pending = connection.pendingFace
                if (pending != null || connection.turnSaveFailed) {
                    Text(
                        text = if (pending == null) {
                            stringResource(R.string.turn_save_failed)
                        } else {
                            stringResource(
                                R.string.turn_pending,
                                connection.faceNames[pending] ?: stringResource(R.string.face_number, pending),
                            )
                        },
                        color = if (pending == null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
                BatteryStatus(
                    percent = connection.batteryPercent,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                )
                Row(
                    modifier = Modifier.align(Alignment.TopEnd),
                ) {
                    IconButton(onClick = onOpenReport) {
                        Icon(
                            painter = painterResource(R.drawable.ic_calendar_24),
                            contentDescription = stringResource(R.string.report),
                        )
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings_24),
                                contentDescription = stringResource(R.string.settings),
                            )
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.connection_settings)) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenConnection()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.rename_faces)) },
                                onClick = {
                                    menuExpanded = false
                                    onRenameFaces()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.terminal)) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenTerminal()
                                },
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = faceListMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                connection.faceNameError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                for (face in 1..12) {
                    val name = connection.faceNames[face]
                    Text(
                        if (name == null) stringResource(R.string.face_number, face)
                        else stringResource(R.string.face_with_name, face, name),
                        color = actionTextColor(connection.faceColors, ReportAction(face, name)),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { historyOpen = true }
                    .height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.history), style = MaterialTheme.typography.titleMedium)
                Icon(
                    painterResource(R.drawable.ic_expand_less_24),
                    contentDescription = null,
                )
            }
        }
    }

    if (historyOpen) {
        ModalBottomSheet(onDismissRequest = { historyOpen = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.65f)
                    .padding(horizontal = 24.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.history), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { historyOpen = false }) {
                        Icon(
                            painterResource(R.drawable.ic_expand_more_24),
                            contentDescription = stringResource(R.string.close_history),
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val visibleEvents = connection.recentEvents
                    if (visibleEvents.isEmpty()) {
                        Text(stringResource(R.string.no_events))
                    } else {
                        visibleEvents.forEach { event ->
                            Text(
                                stringResource(
                                    R.string.event_row,
                                    event.faceName ?: stringResource(R.string.face_number, event.face),
                                    DateFormat.getDateTimeInstance(
                                        DateFormat.SHORT,
                                        DateFormat.SHORT,
                                    ).format(Date(event.timestampMillis)),
                                ),
                                color = actionTextColor(connection.faceColors, event.action),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeDie(
    face: Int?,
    modifier: Modifier = Modifier,
    onTurnStart: () -> Unit = {},
    onTurned: (Int) -> Unit = {},
) {
    var orientation by remember {
        val initialFace = face ?: 1
        val front = Dodecahedron.orientToFace(Rotation.identity, initialFace)
        mutableStateOf(Dodecahedron.makeFaceUpright(front, initialFace))
    }
    var dragging by remember { mutableStateOf(false) }
    var released by remember { mutableStateOf(false) }

    LaunchedEffect(face, dragging) {
        if (dragging || face == null) return@LaunchedEffect
        val start = orientation
        val front = Dodecahedron.orientToFace(start, face)
        if (!start.isSameOrientation(front)) {
            animate(0f, 1f, animationSpec = tween(if (released) 220 else 1600)) { progress, _ ->
                orientation = start.interpolateTo(front, progress.toDouble())
            }
        }
        val upright = Dodecahedron.makeFaceUpright(front, face)
        if (!front.isSameOrientation(upright)) {
            animate(0f, 1f, animationSpec = tween(if (released) 220 else 800)) { progress, _ ->
                orientation = front.interpolateTo(upright, progress.toDouble())
            }
        }
        orientation = upright
        released = false
    }

    val description = if (face == null) {
        stringResource(R.string.die_face_unknown)
    } else {
        stringResource(R.string.face_number, face)
    }
    DieRendering(
        orientation = orientation,
        modifier = modifier
            .semantics { contentDescription = description }
            .dieDrag(
                onStart = {
                    dragging = true
                    onTurnStart()
                },
                onTurn = { orientation = (it * orientation).normalized() },
                onEnd = {
                    onTurned(Dodecahedron.frontFace(orientation))
                    released = true
                    dragging = false
                },
            ),
        showFaceNumbers = face != null || dragging,
    )
}

@Composable
private fun BatteryStatus(percent: Int?, modifier: Modifier = Modifier) {
    val iconColor = MaterialTheme.colorScheme.onSurface
    val levelColor = if (percent != null && percent <= 20) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(width = 28.dp, height = 16.dp)) {
            val borderWidth = 1.5.dp.toPx()
            val bodyWidth = size.width * 0.82f
            drawRoundRect(
                color = iconColor,
                topLeft = Offset.Zero,
                size = Size(bodyWidth, size.height),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                style = Stroke(width = borderWidth),
            )
            val fillWidth = (bodyWidth - borderWidth * 3).coerceAtLeast(0f) *
                ((percent ?: 0).coerceIn(0, 100) / 100f)
            if (fillWidth > 0f) {
                drawRoundRect(
                    color = levelColor,
                    topLeft = Offset(borderWidth * 1.5f, borderWidth * 1.5f),
                    size = Size(fillWidth, size.height - borderWidth * 3),
                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                )
            }
            drawRoundRect(
                color = iconColor,
                topLeft = Offset(bodyWidth, size.height * 0.32f),
                size = Size(size.width - bodyWidth, size.height * 0.36f),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            )
        }
        Text(
            text = if (percent == null) {
                stringResource(R.string.battery_unknown)
            } else {
                stringResource(R.string.battery_percentage, percent)
            },
            style = MaterialTheme.typography.labelMedium,
            color = iconColor,
        )
    }
}

// Google Play limits this request, but this app is installed by hand.
@SuppressLint("BatteryLife")
private fun unrestrictedBatteryIntent(context: Context) = Intent(
    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
    Uri.fromParts("package", context.packageName, null),
)

@Composable
private fun ConnectionSettingsPage(connection: DiceConnection, onBack: () -> Unit) {
    val context = LocalContext.current
    val permissions = arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
    )
    val permissionRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (permissions.all { grants[it] == true }) {
            connection.scan()
        } else {
            connection.permissionDenied()
        }
    }

    var confirmForget by rememberSaveable { mutableStateOf(false) }
    val allowBackground = rememberBackgroundRequest(connection)
    val power = context.getSystemService(PowerManager::class.java)
    var unrestricted by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    val batteryRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        unrestricted = power.isIgnoringBatteryOptimizations(context.packageName)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_back_24),
                    contentDescription = stringResource(R.string.back),
                )
            }
            Text(
                stringResource(R.string.connection_settings),
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        Text(stringResource(R.string.connection_settings_note))
        Text(connection.status, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = {
            if (permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
                connection.scan()
            } else {
                permissionRequest.launch(permissions)
            }
        }) {
            Text(stringResource(R.string.find_die))
        }
        connection.devices.forEach { device ->
            OutlinedButton(onClick = { connection.connect(device) }) {
                Text(device.label)
            }
        }
        if (connection.canDisconnect) {
            OutlinedButton(onClick = { connection.disconnect() }) {
                Text(stringResource(R.string.disconnect))
            }
        }
        if (connection.canForget) {
            OutlinedButton(onClick = { confirmForget = true }) {
                Text(stringResource(R.string.forget_die))
            }
        }
        if (connection.keepConnected && !connection.backgroundAllowed) {
            Text(stringResource(R.string.watch_die_note))
            OutlinedButton(onClick = allowBackground) {
                Text(stringResource(R.string.watch_die))
            }
        }
        if (connection.keepConnected && !unrestricted) {
            Text(stringResource(R.string.background_note))
            OutlinedButton(onClick = { batteryRequest.launch(unrestrictedBatteryIntent(context)) }) {
                Text(stringResource(R.string.allow_background))
            }
        }
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text(stringResource(R.string.forget_die)) },
            text = {
                Text(
                    stringResource(
                        if (connection.terminalReady) R.string.forget_die_confirmation
                        else R.string.forget_die_offline_confirmation,
                    ),
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmForget = false
                    connection.forgetDie()
                }) {
                    Text(stringResource(R.string.forget))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmForget = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
