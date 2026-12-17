package com.meow.garminhudlink.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meow.garminhudlink.AppLanguage
import com.meow.garminhudlink.BuildConfig
import com.meow.garminhudlink.HudService
import com.meow.garminhudlink.LinkPhase
import com.meow.garminhudlink.R
import com.meow.garminhudlink.linkPhase
import com.meow.garminhudlink.bt.BtDevice
import com.meow.garminhudlink.bt.BtScanner
import com.meow.garminhudlink.bt.LogEntry
import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudCommands
import com.meow.garminhudlink.hud.HudOutType
import com.meow.garminhudlink.hud.HudProfile
import com.meow.garminhudlink.hud.HudProtocol
import com.meow.garminhudlink.hud.HudUnits
import com.meow.garminhudlink.nav.ManeuverKind
import com.meow.garminhudlink.nav.NavDumper
import com.meow.garminhudlink.nav.NavDumpRecord
import com.meow.garminhudlink.nav.NavParser
import com.meow.garminhudlink.nav.NavState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ReconScreen(vm: ReconViewModel) {
    val context = LocalContext.current
    // Android 13+ gate: without POST_NOTIFICATIONS nothing can be posted — not even
    // the FGS status line (A16 shade stayed empty with fgOk=true, 2026-12-15 field
    // report). Below 33 it is on by default. Requested from the onboarding Permissions
    // step (fresh installs) or once at wake-up for installs past onboarding, and shown
    // as a row in the Setup Permissions card. The state lives here so the card and the
    // wizard stay in sync.
    var notifPost by remember { mutableStateOf(postNotificationsGranted(context)) }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifPost = granted
        if (!granted) {
            Log.w("ReconScreen", "POST_NOTIFICATIONS denied — shade stays empty")
        } else {
            // The service may have started before the grant: its suppressed post does
            // not resurrect on its own, so re-run startForeground once now.
            HudService.repost(context)
        }
    }
    val profile by vm.profile.collectAsStateWithLifecycle()
    val sendToBt by vm.sendToBt.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val connected by vm.connected.collectAsStateWithLifecycle()
    val paired by vm.paired.collectAsStateWithLifecycle()
    val discovered by vm.discovered.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val notifAccess by vm.notifAccess.collectAsStateWithLifecycle()
    val btPerms by vm.btPerms.collectAsStateWithLifecycle()
    val locationAccess by vm.locationAccess.collectAsStateWithLifecycle()
    val permissionNotice by vm.permissionNotice.collectAsStateWithLifecycle()
    val log by vm.logging.entries.collectAsStateWithLifecycle()
    val dumps by NavDumper.records.collectAsStateWithLifecycle()
    val lastExport by vm.lastExport.collectAsStateWithLifecycle()
    val exportBusy by vm.exportBusy.collectAsStateWithLifecycle()
    val exportError by vm.exportError.collectAsStateWithLifecycle()
    val maneuverRender by vm.maneuverRender.collectAsStateWithLifecycle()
    val liveState by vm.liveState.collectAsStateWithLifecycle()
    val catMode by vm.catMode.collectAsStateWithLifecycle()
    val catWords by vm.catWords.collectAsStateWithLifecycle()
    val catNineLives by vm.catNineLives.collectAsStateWithLifecycle()
    val catNoM by vm.catNoM.collectAsStateWithLifecycle()
    val speedOn by vm.speedOn.collectAsStateWithLifecycle()
    val speedKmh by vm.speedKmh.collectAsStateWithLifecycle()
    val etaMode by vm.etaMode.collectAsStateWithLifecycle()
    val catSounds by vm.catSounds.collectAsStateWithLifecycle()
    val catSoundStatus by vm.catSoundStatus.collectAsStateWithLifecycle()
    val catGreeting by vm.catGreeting.collectAsStateWithLifecycle()
    val dev by vm.devMode.collectAsStateWithLifecycle()
    val showAllBt by vm.showAllBt.collectAsStateWithLifecycle()
    // BuildConfig.DEV_TOOLS is false in release: the Development-mode switch, the heavy
    // recon cards (wire profile, matrix, raw sender, sim-nav) and the "show all BT devices"
    // option stay hidden there even if an old preference was left set by a debug install.
    // The packet log + dumps remain reachable in release through DiagnosticsCard below.
    val devTools = BuildConfig.DEV_TOOLS
    val devActive = devTools && dev
    val redacted by NavParser.redactedCount.collectAsStateWithLifecycle()
    val onboardingDone by vm.onboardingDone.collectAsStateWithLifecycle()
    // Home / Setup split: false = Home, true = Setup. Saved across rotation; the wizard
    // (onboardingDone == false) is a separate full-screen flow, not a page.
    var showSetup by rememberSaveable { mutableStateOf(false) }

    // Ask for POST_NOTIFICATIONS at launch only for installs already past onboarding (the
    // old wake-up behavior). Fresh installs get the prompt from the wizard's Permissions
    // step instead, so it never lands on top of the Welcome/privacy explanation.
    LaunchedEffect(Unit) {
        if (onboardingDone && Build.VERSION.SDK_INT >= 33 && !postNotificationsGranted(context)) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Bluetooth permission request (Nearby devices + Scan on Android 12+, Location below).
    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { vm.refreshPermissions() }

    // Location request from the Permissions card: FINE + COARSE together, as Android 12+
    // requires (field notes). This one only grants/updates the status row and never turns
    // GPS speed on — only the "Speed from GPS" switch (and its own launcher) does that.
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result -> vm.onLocationPermissionsResult(result, enableSpeed = false) }

    // Shared permission actions: the Setup page and the onboarding Permissions step use
    // the same launchers/state as the old single-screen layout.
    val askPost = {
        // The row is already "granted" below API 33, so this guard only keeps the
        // API-33 POST_NOTIFICATIONS constant out of older paths.
        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val askBt = { btPermLauncher.launch(BtScanner.scanPermissionCodes()) }
    val askLocation = {
        locationLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }
    val openNotifSettings = { openNotificationListenerSettings(context) }
    val openBtSettings = { openBluetoothSettings(context) }
    val openMapsSettings = { openMapsNotificationSettings(context) }
    val openAppSettingsAction = { openAppSettings(context) }

    LaunchedEffect(Unit) {
        vm.refreshPermissions()
        vm.refreshPaired()
    }

    // Returning from system settings ("Notification access", app permissions, the
    // notification-shade toggle) must update the checklist without an app restart
    // (field notes). Re-check everything on ON_RESUME, and re-post the status notification
    // if POST_NOTIFICATIONS was granted while we were away.
    LifecycleResumeEffect(vm) {
        vm.refreshPermissions()
        vm.refreshPaired()
        val granted = postNotificationsGranted(context)
        val wasGranted = notifPost
        notifPost = granted
        if (granted && !wasGranted) {
            HudService.repost(context)
        }
        onPauseOrDispose { }
    }

    // Replay from About or Setup: land on Home when the wizard finishes.
    val onRunSetupWizard: () -> Unit = {
        showSetup = false
        vm.replayOnboarding()
    }

    // First run (or "Run setup wizard"): the 4-step wizard owns the whole screen. Skip /
    // Go to Home complete onboarding and reveal Home/Setup.
    if (!onboardingDone) {
        OnboardingScreen(
            vm = vm,
            notifPost = notifPost,
            onAskPost = askPost,
            onAskBt = askBt,
            onGrantLocation = askLocation,
            onOpenNotifSettings = openNotifSettings,
            onOpenBtSettings = openBtSettings,
            onOpenMapsSettings = openMapsSettings,
            onOpenAppSettings = openAppSettingsAction,
            onDone = vm::completeOnboarding,
        )
        return
    }

    // System back from Setup returns to Home instead of leaving the app.
    BackHandler(enabled = showSetup) { showSetup = false }

    Scaffold(
        topBar = {
            if (showSetup) {
                TopAppBar(
                    title = { Text(stringResource(R.string.app_name)) },
                    navigationIcon = {
                        TextButton(onClick = { showSetup = false }) {
                            Text(stringResource(R.string.btn_back))
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(stringResource(R.string.app_name)) },
                    actions = {
                        TextButton(onClick = { showSetup = true }) {
                            Text(stringResource(R.string.btn_setup))
                        }
                    },
                )
            }
        },
    ) { pv ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pv).imePadding(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showSetup) {
                // Setup page: the "wall" lives here now — permissions, device list and the
                // test arrow. Home stays a status + drive screen.
                item {
                    Text(
                        stringResource(R.string.section_setup),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
                item { LanguageCard() }
                item {
                    PermissionsCard(
                        notif = notifAccess,
                        bt = btPerms,
                        locationAccess = locationAccess,
                        notifPost = notifPost,
                        onAskPost = askPost,
                        redacted = redacted,
                        onAsk = askBt,
                        onGrantLocation = askLocation,
                        notice = permissionNotice,
                        onNotifSettings = openNotifSettings,
                        onEnableBt = vm::enableBt,
                        onOpenMapsSettings = openMapsSettings,
                        onOpenAppSettings = openAppSettingsAction,
                    )
                }
                item {
                    BluetoothCard(
                        vm, paired, discovered, scanning, connection,
                        showAllBt, vm::setShowAllBt,
                        onOpenBtSettings = openBtSettings,
                    )
                }
                item {
                    TestArrowCard(connected = connected, onSendTestArrow = vm::sendTestArrow)
                }
                item {
                    OutlinedButton(onClick = onRunSetupWizard) {
                        Text(stringResource(R.string.btn_run_setup_wizard))
                    }
                }
            } else {
                item { HomeStatusCard(vm, onOpenSetup = { showSetup = true }) }
                // Dev-only tools hide behind the About card's Development mode switch
                // (2026-12-14 cleanup): wire profile, verification matrix, raw sender,
                // packet log, notification dumps and sim-nav. Release never composes them.
                if (devActive) {
                    item { ProfileCard(vm, profile, sendToBt) }
                    item { MatrixCard(vm) }
                    item { RawSendCard(vm) }
                    item { LogCard(vm, log, lastExport, exportBusy, exportError) }
                    item { DumpCard(vm, dumps, maneuverRender, exportBusy) }
                    item { DevToolsCard(vm) }
                }
                item {
                LiveCard(
                    vm, liveState, catMode, catWords, catNineLives, catNoM, speedOn, speedKmh, etaMode,
                        catSounds, catSoundStatus, catGreeting, permissionNotice, devActive,
                    )
                }
                // Release diagnostics: users need logs/dumps on a real drive without a
                // debug build. Debug builds show the same stores in LogCard/DumpCard inside
                // dev mode, so this card is release-only and never duplicates the log UI.
                if (!devTools) {
                    item {
                        DiagnosticsCard(vm, log, dumps, lastExport, exportBusy, exportError)
                    }
                }
                item { AboutCard(devActive, devTools, vm::setDevMode, onRunSetupWizard) }
            }
        }
    }
}

/** 4-step first-run wizard: welcome/privacy → permissions → pair/connect → ready. */
private const val ONBOARDING_STEPS = 4

/**
 * Home's compact status header: connection, live navigation and GPS speed, then the one
 * primary action — Stop (connected), Connect HUD (a HUD is saved) or Set up HUD (nothing
 * saved yet). Stop calls the existing [ReconViewModel.disconnect], which keeps the app
 * open; the 10-minute no-link self-shutdown and launch auto-connect are unchanged.
 */
@Composable
private fun HomeStatusCard(vm: ReconViewModel, onOpenSetup: () -> Unit) {
    val connected by vm.connected.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val navActive by vm.navActive.collectAsStateWithLifecycle()
    val speedOn by vm.speedOn.collectAsStateWithLifecycle()
    val speedKmh by vm.speedKmh.collectAsStateWithLifecycle()
    val savedHudAddr by vm.savedHudAddr.collectAsStateWithLifecycle()
    val savedHudName by vm.savedHudName.collectAsStateWithLifecycle()
    val notifAccess by vm.notifAccess.collectAsStateWithLifecycle()
    val btPerms by vm.btPerms.collectAsStateWithLifecycle()
    val device = savedHudName?.takeIf { it.isNotBlank() } ?: savedHudAddr
    val phase = linkPhase(connection)
    val speedText = speedKmh?.let { stringResource(R.string.home_status_speed_value, it) }
        ?: if (speedOn) {
            stringResource(R.string.home_status_speed_waiting)
        } else {
            stringResource(R.string.home_status_speed_off)
        }
    SectionCard(stringResource(R.string.section_status)) {
        StatusRow(
            label = stringResource(R.string.home_status_connection),
            ok = connected,
            stateText = connectionText(connected, connection, device),
            icon = when {
                connected -> "✅"
                phase == LinkPhase.DISCONNECTED -> "⛔"
                else -> "⏳"
            },
            stateColor = when {
                connected -> MaterialTheme.colorScheme.primary
                phase == LinkPhase.DISCONNECTED -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.tertiary
            },
        )
        if (!connected && savedHudAddr != null && phase == LinkPhase.UNREACHABLE) {
            // Stable, localized hint; the raw retry counter/cadence from HudLink stays in logs
            // so the card no longer reflows on every retry tick (1.3.6).
            Caption(stringResource(R.string.home_status_unreachable_hint))
        }
        StatusRow(
            label = stringResource(R.string.home_status_nav),
            ok = navActive,
            stateText = stringResource(
                if (navActive) R.string.home_status_nav_active else R.string.home_status_nav_idle,
            ),
            icon = if (navActive) "🧭" else "·",
            stateColor = if (navActive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        StatusRow(
            label = stringResource(R.string.home_status_speed),
            ok = speedKmh != null,
            stateText = speedText,
            icon = when {
                speedKmh != null -> "✅"
                speedOn -> "⏳"
                else -> "·"
            },
            stateColor = when {
                speedKmh != null -> MaterialTheme.colorScheme.primary
                speedOn -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        // Missing pieces become inline warnings instead of dead ends; the top-bar Setup
        // action is the fix. Revoked permissions reappear here after ON_RESUME.
        if (!notifAccess) NoticeText(stringResource(R.string.home_reminder_notification_access))
        if (!btPerms) NoticeText(stringResource(R.string.home_reminder_bluetooth))
        if (savedHudAddr == null) NoticeText(stringResource(R.string.home_reminder_no_hud))
        when {
            connected -> Button(
                onClick = vm::disconnect,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.btn_stop_hud)) }
            savedHudAddr != null -> Button(
                onClick = vm::connectSaved,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.btn_connect_hud)) }
            else -> Button(
                onClick = onOpenSetup,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.btn_setup_hud)) }
        }
        Caption(stringResource(R.string.home_stop_caption))
    }
}

/**
 * Localized one-line connection wording for Home, Setup and the wizard summary. The raw
 * HudLink text (retry counters/cadence) is mapped to a stable phase so the UI never shows
 * English retry internals or reflows as attempts tick (1.3.6).
 */
@Composable
private fun connectionText(connected: Boolean, connection: String, device: String?): String {
    if (connected) {
        return if (device != null) {
            stringResource(R.string.home_status_connected_to, device)
        } else {
            stringResource(R.string.home_status_connected)
        }
    }
    return when (linkPhase(connection)) {
        LinkPhase.CONNECTING -> stringResource(R.string.home_status_connecting)
        LinkPhase.DISCONNECTED -> stringResource(R.string.home_status_disconnected)
        LinkPhase.BLUETOOTH_OFF -> stringResource(R.string.home_status_bt_off)
        LinkPhase.BT_PERMISSION -> stringResource(R.string.home_status_bt_permission)
        LinkPhase.UNREACHABLE -> stringResource(R.string.home_status_unreachable)
        LinkPhase.CONNECTED -> stringResource(R.string.home_status_connected)
    }
}

/**
 * Compact permission row for the wizard: label + state + optional inline action. The
 * Setup page reuses the fuller [PermissionsCard] with every button and the long caption.
 */
@Composable
private fun WizardPermissionRow(
    label: String,
    ok: Boolean,
    stateText: String = stringResource(if (ok) R.string.status_granted else R.string.status_missing),
    icon: String = if (ok) "✅" else "⛔",
    stateColor: Color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    primaryAction: Boolean = false,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(icon, modifier = Modifier.clearAndSetSemantics {})
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(stateText, color = stateColor, style = MaterialTheme.typography.labelMedium)
        }
        if (actionLabel != null && onAction != null) {
            if (primaryAction) {
                Button(onClick = onAction) { Text(actionLabel) }
            } else {
                OutlinedButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

/**
 * First-run setup wizard (4 short steps): welcome/privacy → permissions → pair/connect →
 * ready. Shown while [ReconViewModel.onboardingDone] is false (fresh install, or after
 * "Run setup wizard"). Skip setup / Go to Home complete onboarding; anything still missing
 * shows up as a Setup reminder on Home. Existing installs skip the wizard by default
 * (HudPrefs.onboardingDone defaults to true when a HUD was already saved).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun OnboardingScreen(
    vm: ReconViewModel,
    notifPost: Boolean,
    onAskPost: () -> Unit,
    onAskBt: () -> Unit,
    onGrantLocation: () -> Unit,
    onOpenNotifSettings: () -> Unit,
    onOpenBtSettings: () -> Unit,
    onOpenMapsSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onDone: () -> Unit,
) {
    var step by rememberSaveable { mutableStateOf(0) }
    val notifAccess by vm.notifAccess.collectAsStateWithLifecycle()
    val btPerms by vm.btPerms.collectAsStateWithLifecycle()
    val locationAccess by vm.locationAccess.collectAsStateWithLifecycle()
    val redacted by NavParser.redactedCount.collectAsStateWithLifecycle()
    val permissionNotice by vm.permissionNotice.collectAsStateWithLifecycle()
    val paired by vm.paired.collectAsStateWithLifecycle()
    val discovered by vm.discovered.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val connected by vm.connected.collectAsStateWithLifecycle()
    val savedHudAddr by vm.savedHudAddr.collectAsStateWithLifecycle()
    val savedHudName by vm.savedHudName.collectAsStateWithLifecycle()
    val showAllBt by vm.showAllBt.collectAsStateWithLifecycle()
    val lastStep = ONBOARDING_STEPS - 1

    // System back walks the wizard backwards before leaving the app.
    BackHandler(enabled = step > 0) { step -= 1 }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    // The Ready step has its own "Go to Home"; earlier steps can skip.
                    if (step < lastStep) {
                        TextButton(onClick = onDone) {
                            Text(stringResource(R.string.btn_skip_setup))
                        }
                    }
                },
            )
        },
    ) { pv ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pv)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Caption(stringResource(R.string.onboarding_step, step + 1, ONBOARDING_STEPS))
            when (step) {
                0 -> WelcomeStep()
                1 -> PermissionsStep(
                    notifAccess = notifAccess,
                    btPerms = btPerms,
                    notifPost = notifPost,
                    locationAccess = locationAccess,
                    redacted = redacted,
                    permissionNotice = permissionNotice,
                    onAskPost = onAskPost,
                    onAskBt = onAskBt,
                    onGrantLocation = onGrantLocation,
                    onOpenNotifSettings = onOpenNotifSettings,
                    onOpenMapsSettings = onOpenMapsSettings,
                    onOpenAppSettings = onOpenAppSettings,
                )
                2 -> PairStep(
                    vm = vm,
                    paired = paired,
                    discovered = discovered,
                    scanning = scanning,
                    connection = connection,
                    connected = connected,
                    showAllBt = showAllBt,
                    onShowAllBt = vm::setShowAllBt,
                    onOpenBtSettings = onOpenBtSettings,
                )
                else -> ReadyStep(
                    connected = connected,
                    connection = connection,
                    savedHudAddr = savedHudAddr,
                    savedHudName = savedHudName,
                    notifAccess = notifAccess,
                    btPerms = btPerms,
                    onSendTestArrow = vm::sendTestArrow,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (step > 0) {
                    OutlinedButton(
                        onClick = { step -= 1 },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.btn_back)) }
                }
                Button(
                    onClick = { if (step < lastStep) step += 1 else onDone() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(
                            when {
                                step == 0 -> R.string.btn_get_started
                                step == 2 && !connected -> R.string.btn_continue_without_hud
                                step == lastStep -> R.string.btn_go_home
                                else -> R.string.btn_next
                            },
                        ),
                    )
                }
            }
        }
    }
}

/** Step 1 — Welcome / privacy. */
@Composable
private fun WelcomeStep() {
    Text(
        stringResource(R.string.onboarding_welcome_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        stringResource(R.string.onboarding_welcome_body),
        style = MaterialTheme.typography.bodyMedium,
    )
    LanguageCard()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrivacyBullet(stringResource(R.string.onboarding_privacy_no_network))
            PrivacyBullet(stringResource(R.string.onboarding_privacy_notifications))
            PrivacyBullet(stringResource(R.string.onboarding_privacy_location))
            PrivacyBullet(stringResource(R.string.onboarding_privacy_diagnostics))
        }
    }
}

@Composable
private fun PrivacyBullet(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "•",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

/** Step 2 — Permissions (compact required/optional rows; skip is always available). */
@Composable
private fun PermissionsStep(
    notifAccess: Boolean,
    btPerms: Boolean,
    notifPost: Boolean,
    locationAccess: LocationAccess,
    redacted: Int,
    permissionNotice: String?,
    onAskPost: () -> Unit,
    onAskBt: () -> Unit,
    onGrantLocation: () -> Unit,
    onOpenNotifSettings: () -> Unit,
    onOpenMapsSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    Text(
        stringResource(R.string.section_permissions),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        stringResource(R.string.onboarding_permissions_body),
        style = MaterialTheme.typography.bodyMedium,
    )
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WizardPermissionRow(
                label = stringResource(R.string.perm_notification_access),
                ok = notifAccess,
                actionLabel = if (!notifAccess) stringResource(R.string.btn_open_settings) else null,
                onAction = if (!notifAccess) onOpenNotifSettings else null,
            )
            Caption(stringResource(R.string.onboarding_notif_access_why))
            WizardPermissionRow(
                label = stringResource(R.string.perm_bluetooth),
                ok = btPerms,
                actionLabel = if (!btPerms) stringResource(R.string.btn_grant) else null,
                onAction = if (!btPerms) onAskBt else null,
                primaryAction = true,
            )
            Caption(stringResource(R.string.onboarding_bt_why))
            WizardPermissionRow(
                label = stringResource(R.string.perm_post_notifications),
                ok = notifPost,
                actionLabel = if (!notifPost) stringResource(R.string.btn_grant) else null,
                onAction = if (!notifPost) onAskPost else null,
                primaryAction = true,
            )
            Caption(stringResource(R.string.onboarding_post_notif_why))
            WizardPermissionRow(
                label = stringResource(R.string.perm_location),
                ok = locationAccess == LocationAccess.GRANTED,
                stateText = when (locationAccess) {
                    LocationAccess.GRANTED -> stringResource(R.string.status_granted)
                    LocationAccess.APPROXIMATE -> stringResource(R.string.status_approximate)
                    LocationAccess.MISSING -> stringResource(R.string.status_missing)
                },
                icon = when (locationAccess) {
                    LocationAccess.GRANTED -> "✅"
                    LocationAccess.APPROXIMATE -> "⚠️"
                    LocationAccess.MISSING -> "⛔"
                },
                stateColor = when (locationAccess) {
                    LocationAccess.GRANTED -> MaterialTheme.colorScheme.primary
                    LocationAccess.APPROXIMATE -> MaterialTheme.colorScheme.tertiary
                    LocationAccess.MISSING -> MaterialTheme.colorScheme.error
                },
                actionLabel = if (locationAccess != LocationAccess.GRANTED) {
                    stringResource(R.string.btn_grant)
                } else {
                    null
                },
                onAction = if (locationAccess != LocationAccess.GRANTED) onGrantLocation else null,
            )
            Caption(stringResource(R.string.onboarding_location_why))
            WizardPermissionRow(
                label = stringResource(R.string.perm_sensitive_notifications),
                ok = redacted == 0,
                stateText = if (redacted == 0) {
                    stringResource(R.string.status_ok)
                } else {
                    stringResource(R.string.status_hidden_count, redacted)
                },
                stateColor = if (redacted == 0) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                actionLabel = if (redacted > 0) stringResource(R.string.btn_open_settings) else null,
                onAction = if (redacted > 0) onOpenMapsSettings else null,
            )
            Caption(stringResource(R.string.onboarding_sensitive_why))
        }
    }
    permissionNotice?.let { NoticeText(it) }
    if (!notifAccess || !btPerms) {
        NoticeText(stringResource(R.string.onboarding_permissions_hint))
    }
    OutlinedButton(onClick = onOpenAppSettings) {
        Text(stringResource(R.string.btn_app_settings))
    }
    Caption(stringResource(R.string.onboarding_app_settings_hint))
}

/** Step 3 — Pair & connect (reuses the Bluetooth card; continuing without a HUD is fine). */
@Composable
private fun PairStep(
    vm: ReconViewModel,
    paired: List<BtDevice>,
    discovered: List<BtDevice>,
    scanning: Boolean,
    connection: String,
    connected: Boolean,
    showAllBt: Boolean,
    onShowAllBt: (Boolean) -> Unit,
    onOpenBtSettings: () -> Unit,
) {
    Text(
        stringResource(R.string.onboarding_pair_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        stringResource(R.string.onboarding_pair_body),
        style = MaterialTheme.typography.bodyMedium,
    )
    BluetoothCard(
        vm, paired, discovered, scanning, connection, showAllBt, onShowAllBt,
        onOpenBtSettings = onOpenBtSettings,
    )
    if (!connected) {
        Caption(stringResource(R.string.onboarding_pair_hint))
    }
}

/** Step 4 — Ready: summary, optional test arrow when connected, Go to Home. */
@Composable
private fun ReadyStep(
    connected: Boolean,
    connection: String,
    savedHudAddr: String?,
    savedHudName: String?,
    notifAccess: Boolean,
    btPerms: Boolean,
    onSendTestArrow: () -> Unit,
) {
    Text(
        stringResource(R.string.onboarding_ready_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        stringResource(R.string.onboarding_ready_body),
        style = MaterialTheme.typography.bodyMedium,
    )
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val device = savedHudName?.takeIf { it.isNotBlank() } ?: savedHudAddr
            StatusRow(
                label = stringResource(R.string.home_status_connection),
                ok = connected,
                stateText = connectionText(connected, connection, device),
            )
            StatusRow(stringResource(R.string.perm_notification_access), notifAccess)
            StatusRow(stringResource(R.string.perm_bluetooth), btPerms)
            Caption("• " + stringResource(R.string.onboarding_ready_check_arrow))
            Caption("• " + stringResource(R.string.onboarding_ready_check_speed))
            Caption("• " + stringResource(R.string.onboarding_ready_check_autoconnect))
        }
    }
    if (connected) {
        Button(onClick = onSendTestArrow) {
            Text(stringResource(R.string.btn_send_test_arrow))
        }
        Caption(stringResource(R.string.onboarding_ready_test_hint))
    } else {
        Caption(stringResource(R.string.onboarding_ready_test_off))
    }
}

/**
 * Setup "test arrow": with the HUD connected, send a right arrow + 300 m so the user can
 * confirm the HUD paints. Uses the live wire profile and link; logged like every packet.
 */
@Composable
private fun TestArrowCard(connected: Boolean, onSendTestArrow: () -> Unit) {
    SectionCard(stringResource(R.string.section_test_arrow)) {
        Caption(stringResource(R.string.test_arrow_caption))
        Button(onClick = onSendTestArrow, enabled = connected) {
            Text(stringResource(R.string.btn_send_test_arrow))
        }
        if (!connected) {
            Caption(stringResource(R.string.test_arrow_connect_first))
        }
    }
}

private fun postNotificationsGranted(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

private fun openNotificationListenerSettings(ctx: Context) {
    runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        .onFailure { Log.w("ReconScreen", "cannot open notification-listener settings", it) }
}

/** System Bluetooth settings — the only place to pair a Garmin HUD / HUD+ (SPP has no
 *  in-app pairing); used by the Setup page and the wizard's Pair & connect step. */
private fun openBluetoothSettings(ctx: Context) {
    runCatching { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        .onFailure { Log.w("ReconScreen", "cannot open Bluetooth settings", it) }
}

private fun openAppSettings(ctx: Context) {
    runCatching {
        ctx.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${ctx.packageName}".toUri(),
            ),
        )
    }.onFailure { Log.w("ReconScreen", "cannot open app settings", it) }
}

/**
 * Maps' per-app notification settings. `ACTION_APP_NOTIFICATION_SETTINGS` is API 26+; on
 * API 24-25 the old call threw inside runCatching and the button silently did nothing
 * (field notes). Fall back to Maps' app-details screen on older releases, and to app
 * details whenever the per-app screen cannot be opened.
 */
private fun openMapsNotificationSettings(ctx: Context) {
    val mapsPackage = "com.google.android.apps.maps"
    val appDetails = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        "package:$mapsPackage".toUri(),
    )
    val opened = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, mapsPackage),
            )
        } else {
            ctx.startActivity(appDetails)
        }
    }.isSuccess
    if (!opened) {
        runCatching { ctx.startActivity(appDetails) }
            .onFailure { Log.w("ReconScreen", "cannot open Maps notification settings", it) }
    }
}

@Suppress("DEPRECATION")
private fun appVersionName(ctx: Context): String = runCatching {
    val info = if (Build.VERSION.SDK_INT >= 33) {
        ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0L))
    } else {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    }
    info.versionName
}.getOrNull() ?: "unknown"

/**
 * Debug builds keep the ①–⑧ step numbers of the recon walkthrough; release builds show the
 * normal app only, so the numbered cards would leave gaps (① ② ⑧) and get plain titles.
 * The number itself is locale-independent; only the section name is translated.
 */
@Composable
private fun sectionTitle(number: String, @StringRes titleRes: Int): String {
    val title = stringResource(titleRes)
    return if (BuildConfig.DEV_TOOLS) "$number $title" else title
}

/**
 * In-app language selector (1.3, second-user request): System default / English / Polski /
 * Deutsch. Picking a language persists it and recreates the activity; the HUD-link/status
 * strings and debug cards remain English for now. Shown on Setup and the wizard welcome.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageCard() {
    val context = LocalContext.current
    val current = AppLanguage.currentTag(context)
    SectionCard(stringResource(R.string.language_title)) {
        Caption(stringResource(R.string.language_caption))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                AppLanguage.SYSTEM to R.string.language_system,
                "en" to R.string.language_en,
                "pl" to R.string.language_pl,
                "de" to R.string.language_de,
            ).forEach { (tag, label) ->
                FilterChip(
                    selected = current == tag,
                    onClick = { AppLanguage.set(context, tag) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}

@Composable
private fun Caption(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NoticeText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

/** Non-interactive status label — replaces the old `AssistChip(onClick = {})` fake
 *  buttons that TalkBack announced as actionable controls that did nothing (field notes). */
@Composable
private fun StatusBadge(text: String, warning: Boolean = false) {
    Surface(
        color = if (warning) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        contentColor = if (warning) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        },
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/**
 * One accessible switch row: the label and the switch form a single toggleable node
 * (Role.Switch, merged semantics) instead of an unlabeled thumb plus a dead label.
 * Tapping anywhere on the row toggles it (field notes).
 */
@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(
            label,
            Modifier.padding(start = 8.dp).weight(1f),
            // Grey the whole row, not just the switch, when a sub-feature is gated off.
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
        )
    }
}

@Composable
private fun StatusRow(
    label: String,
    ok: Boolean,
    stateText: String = stringResource(if (ok) R.string.status_granted else R.string.status_missing),
    icon: String = if (ok) "✅" else "⛔",
    stateColor: Color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    ) {
        // Decorative emoji: the state word below carries the meaning for TalkBack.
        Text(icon, modifier = Modifier.clearAndSetSemantics {})
        Text(label, Modifier.weight(1f))
        Text(stateText, color = stateColor, style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionsCard(
    notif: Boolean,
    bt: Boolean,
    locationAccess: LocationAccess,
    notifPost: Boolean,
    onAskPost: () -> Unit,
    redacted: Int,
    onAsk: () -> Unit,
    onGrantLocation: () -> Unit,
    notice: String?,
    onNotifSettings: () -> Unit,
    onEnableBt: () -> Unit,
    onOpenMapsSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    SectionCard(sectionTitle("①", R.string.section_permissions)) {
        StatusRow(stringResource(R.string.perm_notification_access), notif)
        StatusRow(stringResource(R.string.perm_bluetooth), bt)
        StatusRow(
            label = stringResource(R.string.perm_location),
            ok = locationAccess == LocationAccess.GRANTED,
            stateText = when (locationAccess) {
                LocationAccess.GRANTED -> stringResource(R.string.status_granted)
                LocationAccess.APPROXIMATE -> stringResource(R.string.status_approximate)
                LocationAccess.MISSING -> stringResource(R.string.status_missing)
            },
            icon = when (locationAccess) {
                LocationAccess.GRANTED -> "✅"
                LocationAccess.APPROXIMATE -> "⚠️"
                LocationAccess.MISSING -> "⛔"
            },
            stateColor = when (locationAccess) {
                LocationAccess.GRANTED -> MaterialTheme.colorScheme.primary
                LocationAccess.APPROXIMATE -> MaterialTheme.colorScheme.tertiary
                LocationAccess.MISSING -> MaterialTheme.colorScheme.error
            },
        )
        StatusRow(stringResource(R.string.perm_post_notifications), notifPost)
        // Field report 2026-12-15: while the phone slept in the mount, Android hid
        // Maps' confidential notification content and the HUD missed a turn on a
        // stale 50 m. The allowance lives outside the runtime permission dialogs,
        // so give it a row here — with the empirical witness the parser keeps.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        ) {
            Text(
                if (redacted == 0) "✅" else "⚠️",
                modifier = Modifier.clearAndSetSemantics {},
            )
            Text(stringResource(R.string.perm_sensitive_notifications), Modifier.weight(1f))
            Text(
                if (redacted == 0) {
                    stringResource(R.string.status_ok)
                } else {
                    stringResource(R.string.status_hidden_count, redacted)
                },
                color = if (redacted == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        notice?.let { NoticeText(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (locationAccess != LocationAccess.GRANTED) {
                Button(onClick = onGrantLocation) { Text(stringResource(R.string.btn_grant_location)) }
            }
            OutlinedButton(onClick = onNotifSettings) {
                Text(stringResource(R.string.btn_notification_access_settings))
            }
            if (!notifPost) Button(onClick = onAskPost) { Text(stringResource(R.string.btn_grant_notifications)) }
            if (!bt) Button(onClick = onAsk) { Text(stringResource(R.string.btn_grant_bluetooth)) }
            OutlinedButton(onClick = onEnableBt) { Text(stringResource(R.string.btn_enable_bluetooth)) }
            OutlinedButton(onClick = onOpenMapsSettings) {
                Text(stringResource(R.string.btn_open_maps_notification_settings))
            }
            OutlinedButton(onClick = onOpenAppSettings) { Text(stringResource(R.string.btn_app_settings)) }
        }
        Caption(stringResource(R.string.permissions_caption))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BluetoothCard(
    vm: ReconViewModel,
    paired: List<BtDevice>,
    discovered: List<BtDevice>,
    scanning: Boolean,
    connection: String,
    showAll: Boolean,
    onShowAll: (Boolean) -> Unit,
    onOpenBtSettings: () -> Unit,
) {
    val connected by vm.connected.collectAsStateWithLifecycle()
    val savedHudName by vm.savedHudName.collectAsStateWithLifecycle()
    val savedHudAddr by vm.savedHudAddr.collectAsStateWithLifecycle()
    val device = savedHudName?.takeIf { it.isNotBlank() } ?: savedHudAddr
    SectionCard(sectionTitle("②", R.string.section_bluetooth)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::startScan, enabled = !scanning) {
                Text(stringResource(if (scanning) R.string.btn_scanning else R.string.btn_scan))
            }
            OutlinedButton(onClick = vm::stopScan) { Text(stringResource(R.string.btn_stop)) }
            OutlinedButton(onClick = vm::refreshPaired) { Text(stringResource(R.string.btn_refresh_paired)) }
            OutlinedButton(onClick = onOpenBtSettings) {
                Text(stringResource(R.string.btn_open_bluetooth_settings))
            }
        }
        Text(connectionText(connected, connection, device), style = MaterialTheme.typography.labelLarge)
        val all = paired + discovered.filterNot { d -> paired.any { it.address == d.address } }
        // Default filter: only names containing "HUD". "Show all BT devices" is available
        // to everyone (not just debug): a plain HUD or an unnamed paired device may not
        // advertise a HUD name, and SPP has no other way to reach it (plan §2.3).
        val visible = if (showAll) all else all.filter { it.name?.contains("HUD", true) == true }
        SwitchRow(stringResource(R.string.bluetooth_show_all), showAll, onShowAll)
        if (visible.isEmpty()) {
            Caption(stringResource(R.string.bluetooth_empty))
        }
        visible.forEach { d ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        d.name ?: stringResource(R.string.bluetooth_unknown_name),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        stringResource(
                            if (d.bonded) R.string.bluetooth_device_paired else R.string.bluetooth_device_new,
                            d.address,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Button(onClick = { vm.connect(d.address, d.name) }) { Text(stringResource(R.string.btn_connect)) }
            }
        }
        if (connected) {
            OutlinedButton(onClick = vm::disconnect) { Text(stringResource(R.string.btn_disconnect)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileCard(vm: ReconViewModel, profile: HudProfile, sendToBt: Boolean) {
    SectionCard("③ Wire profile") {
        var expanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = profile.label,
                onValueChange = {},
                readOnly = true,
                label = { Text("Header × stuffing") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier = Modifier.menuAnchor().fillMaxWidth(),
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                HudProfile.ALL.forEach { p ->
                    DropdownMenuItem(
                        text = { Text(p.label) },
                        onClick = {
                            vm.setProfile(p)
                            expanded = false
                        },
                    )
                }
            }
        }
        SwitchRow("Send to HUD when connected", sendToBt, vm::setSendToBt)
        Caption(
            "Default = Garminuino verbatim (0x7B + 0x10 stuffing). " +
                "The matrix buttons below override the current profile and try every combination. " +
                "“Send to HUD” is remembered across launches.",
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatrixCard(vm: ReconViewModel) {
    SectionCard("④ M0 verification matrix") {
        Caption(
            "Each button sends one command and logs the exact bytes. " +
                "Watch the HUD — note which buttons make it respond (or not).",
        )

        Text("Test 1+2 — framing matrix: SetDirection(RIGHT) under all 6 profiles", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudProfile.ALL.forEach { p ->
                OutlinedButton(onClick = {
                    vm.sendPayload("matrix:${p.id} direction RIGHT", HudCommands.direction(HudAngle.RIGHT), p)
                }) { Text(p.id) }
            }
        }

        Text("Test 3 — all angles, simple form (current profile)", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudAngle.entries.filter { it != HudAngle.AS_DIRECTION }.forEach { a ->
                OutlinedButton(onClick = { vm.sendPayload("dir ${a.name}", HudCommands.direction(a)) }) {
                    Text(a.name.replace("_", " "))
                }
            }
            // M0 round 2: "CLEAR" (type=Lane, angle 0) did not erase the arrow.
            // eOutType.Off(0) is the natural "arrow off" encoding — probe it.
            OutlinedButton(onClick = {
                vm.sendPayload(
                    "dir CLEAR·Off",
                    HudCommands.direction(HudAngle.AS_DIRECTION, HudOutType.OFF),
                )
            }) { Text("CLEAR·Off") }
            OutlinedButton(onClick = {
                vm.sendPayload("dir CLEAR (lane·0)", HudCommands.direction(HudAngle.AS_DIRECTION))
            }) { Text("CLEAR·lane0") }
        }

        Text("Test 3b — extended forms (roundabouts, arrival flag)", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                vm.sendPayload("arrival L", HudCommands.direction(HudAngle.LEFT, HudOutType.RIGHT_FLAG, HudAngle.AS_DIRECTION))
            }) { Text("Arrival L") }
            OutlinedButton(onClick = {
                vm.sendPayload("arrival R", HudCommands.direction(HudAngle.RIGHT, HudOutType.RIGHT_FLAG, HudAngle.AS_DIRECTION))
            }) { Text("Arrival R") }
            OutlinedButton(onClick = {
                vm.sendPayload("rb L", HudCommands.direction(HudAngle.LEFT, HudOutType.LEFT_ROUNDABOUT, HudAngle.LEFT))
            }) { Text("Roundabout L") }
            OutlinedButton(onClick = {
                vm.sendPayload("rb R", HudCommands.direction(HudAngle.RIGHT, HudOutType.RIGHT_ROUNDABOUT, HudAngle.RIGHT))
            }) { Text("Roundabout R") }
            OutlinedButton(onClick = {
                vm.sendPayload("uturn L", HudCommands.direction(HudAngle.DOWN, HudOutType.LEFT_ROUNDABOUT, HudAngle.DOWN))
            }) { Text("U-turn L") }
            // §9.20 hardware question: which ring decoration does THIS unit draw for each
            // roundabout type? Live nav now sends ccw→RIGHT_ROUNDABOUT; probe both sides.
            OutlinedButton(onClick = {
                vm.sendPayload("rb ccw L (type R)", HudCommands.direction(HudAngle.LEFT, HudOutType.RIGHT_ROUNDABOUT, HudAngle.LEFT))
            }) { Text("rb ccw L") }
            OutlinedButton(onClick = {
                vm.sendPayload("rb cw L (type L)", HudCommands.direction(HudAngle.LEFT, HudOutType.LEFT_ROUNDABOUT, HudAngle.LEFT))
            }) { Text("rb cw L") }
            OutlinedButton(onClick = {
                vm.sendPayload("rb ccw uturn", HudCommands.direction(HudAngle.DOWN, HudOutType.RIGHT_ROUNDABOUT, HudAngle.DOWN))
            }) { Text("rb uturn ccw") }
            OutlinedButton(onClick = {
                vm.sendPayload("rb ccw straight", HudCommands.direction(HudAngle.STRAIGHT, HudOutType.RIGHT_ROUNDABOUT, HudAngle.STRAIGHT))
            }) { Text("rb straight ccw") }
        }

        Text("Test 4+5 — distance digits & decimals", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.sendPayload("300 m", HudCommands.distance(300f, HudUnits.METRES)) }) { Text("300 m") }
            OutlinedButton(onClick = { vm.sendPayload("1050 m", HudCommands.distance(1050f, HudUnits.METRES)) }) { Text("1050 m") }
            OutlinedButton(onClick = { vm.sendPayload("1.5 km", HudCommands.distance(1.5f, HudUnits.KILOMETRES)) }) { Text("1.5 km") }
            OutlinedButton(onClick = { vm.sendPayload("0.5 km", HudCommands.distance(0.5f, HudUnits.KILOMETRES)) }) { Text("0.5 km") }
            OutlinedButton(onClick = { vm.sendPayload("0.5 mi", HudCommands.distance(0.5f, HudUnits.MILES)) }) { Text("0.5 mi") }
            OutlinedButton(onClick = { vm.sendPayload("dist CLEAR", HudCommands.clearDistance()) }) { Text("Clear dist") }
        }

        Text("Test 6 — lanes byte order (outline-first vs swapped)", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.sendPayload("lanes outline-first", HudCommands.lanes(0x2A, 0x15)) }) {
                Text("outline 15 / arrow 2A")
            }
            OutlinedButton(onClick = { vm.sendPayload("lanes swapped", HudCommands.lanes(0x15, 0x2A)) }) {
                Text("arrow 15 / outline 2A")
            }
        }

        Text("Test 7 — time & remaining", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.sendPayload("remain 1:23", HudCommands.remainTime(1, 23, false)) }) { Text("Remain 1:23") }
            OutlinedButton(onClick = { vm.sendPayload("now 9:05", HudCommands.currentTime(9, 5)) }) { Text("Now 9:05") }
            OutlinedButton(onClick = { vm.sendPayload("time CLEAR", HudCommands.clearTime()) }) { Text("Clear time") }
            // M0 round 3: the 8-byte clear omits the flag byte (the remaining-time icon
            // toggle), so the icon survives it. This 9-byte variant sends flag=0 explicitly.
            // Test: Remain 1:23 → Clear time·9B → icon gone?
            OutlinedButton(onClick = { vm.sendPayload("time CLEAR·9B", HudCommands.clearTimeFull()) }) { Text("Clear time·9B") }
        }

        Text("Test 7b — speed", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.sendPayload("speed 72", HudCommands.setSpeed(72, true)) }) { Text("Speed 72") }
            OutlinedButton(onClick = {
                vm.sendPayload("warn 72/60", HudCommands.setSpeedWarning(72, 60, true, true, true))
            }) { Text("Warn 72/60") }
            OutlinedButton(onClick = { vm.sendPayload("speed CLEAR", HudCommands.clearSpeedKeepIcon()) }) { Text("Clear speed") }
            // M0 round 2: the all-zero clear (Garminuino's clearSpeedAndWarning) is ignored by
            // the HUD — "Clear speed" above now sends the decoded working variant (digits blank,
            // icon FF). The probes below document the full 0x06 digit decode.
            OutlinedButton(onClick = {
                vm.sendPayload(
                    "speed clr 0A",
                    byteArrayOf(0x06, 0x0A, 0x0A, 0x0A, 0x00, 0x0A, 0x0A, 0x0A, 0x00, 0x00),
                )
            }) { Text("Clr·0A") }
            OutlinedButton(onClick = {
                vm.sendPayload(
                    "speed clr icon",
                    byteArrayOf(0x06, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF.toByte()),
                )
            }) { Text("Clr·icon") }
            OutlinedButton(onClick = {
                vm.sendPayload(
                    "speed ones=0A + icon",
                    byteArrayOf(0x06, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x0A, 0x00, 0xFF.toByte()),
                )
            }) { Text("Ones=0A") }
            OutlinedButton(onClick = {
                vm.sendPayload(
                    "speed clr 0A + icon",
                    byteArrayOf(0x06, 0x0A, 0x0A, 0x0A, 0xFF.toByte(), 0x0A, 0x0A, 0x0A, 0x00, 0xFF.toByte()),
                )
            }) { Text("Clr·0A+icon") }
        }

        Text("Test 8 — alphabet probe (0x03 packet with character codes!)", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.sendPayload("alphabet ABCD", HudCommands.alphabet('A', 'B', 'C', 'D')) }) { Text("ABCD") }
            OutlinedButton(onClick = { vm.sendPayload("alphabet 0123", HudCommands.alphabet('0', '1', '2', '3')) }) { Text("0123") }
            OutlinedButton(onClick = { vm.sendPayload("alphabet ETA", HudCommands.alphabet('E', 'T', 'A', ' ')) }) { Text("ETA␣") }
            // M0 round 1: only positions a/c/d rendered, and only odd bytes (A✓C✓E✓, B✗D✗T✗);
            // digits never rendered. These probes separate "stride-2 sampling" from "all slots",
            // test a 3-char window, and check lowercase.
            OutlinedButton(onClick = { vm.sendPayload("alphabet posB", HudCommands.alphabet('X', 'A', 'X', 'X')) }) { Text("X A X X") }
            OutlinedButton(onClick = { vm.sendPayload("alphabet ACE", HudCommands.alphabet('A', 'X', 'C', 'E')) }) { Text("A X C E") }
            OutlinedButton(onClick = { vm.sendPayload("alphabet lower", HudCommands.alphabet('a', 'X', 'c', 'X')) }) { Text("a X c X") }
            // Round 2: XAXX painted A at slot b → all four slots paint; it's a subset font,
            // not stride sampling. G I K M are all odd with bit5 clear → predicted to paint.
            OutlinedButton(onClick = { vm.sendPayload("alphabet GIKM", HudCommands.alphabet('G', 'I', 'K', 'M')) }) { Text("G I K M") }
            // M0 round 4: the HUD+'s own first display (pairing mode) is "PAIR" — the
            // firmware font must contain P/A/I/R. Probe whether the 0x03 text mode shares that font
            // (P=0x50, R=0x52 untested; A and I are known-good from earlier rounds).
            OutlinedButton(onClick = { vm.sendPayload("alphabet PAIR", HudCommands.alphabet('P', 'A', 'I', 'R')) }) { Text("PAIR") }
            // M2: user report — the HUD+ shows "OK" on Bluetooth connect, so O may be in the
            // font after all (M0 never probed it). Probe O/W/N/Y + the cat-noise words; if a
            // letter is dead the slot comes back blank, so position tells us which is which.
            OutlinedButton(onClick = { vm.sendPayload("font probe OWNY", HudCommands.alphabet('O', 'W', 'N', 'Y')) }) { Text("O W N Y") }
            OutlinedButton(onClick = { vm.sendPayload("font probe MEOW", HudCommands.alphabet('M', 'E', 'O', 'W')) }) { Text("MEOW") }
            OutlinedButton(onClick = { vm.sendPayload("font probe NYAA", HudCommands.alphabet('N', 'Y', 'A', 'A')) }) { Text("NYAA") }
            OutlinedButton(onClick = vm::fontSweep) { Text("Font sweep 🐾") }
        }

        Text("Test 9 — camera / GPS / brightness probes", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.sendPayload("camera ON", HudCommands.cameraIcon(true)) }) { Text("Camera on") }
            OutlinedButton(onClick = { vm.sendPayload("camera OFF", HudCommands.cameraIcon(false)) }) { Text("Camera off") }
            OutlinedButton(onClick = { vm.sendPayload("gps ON", HudCommands.gpsLabel(true)) }) { Text("GPS on") }
            OutlinedButton(onClick = { vm.sendRawFrame("auto-brightness frame", HudCommands.AUTO_BRIGHTNESS_FRAME) }) {
                Text("Auto-bright")
            }
            OutlinedButton(onClick = { vm.sendRawFrame("brightness 0", HudCommands.brightnessFrame(0)) }) { Text("Bright 0%") }
            OutlinedButton(onClick = { vm.sendRawFrame("brightness 50", HudCommands.brightnessFrame(50)) }) { Text("Bright 50%") }
            OutlinedButton(onClick = { vm.sendRawFrame("brightness 100", HudCommands.brightnessFrame(100)) }) { Text("Bright 100%") }
            // M0 round 1: brightness 0 was ignored while 50/100 worked — find the floor.
            OutlinedButton(onClick = { vm.sendRawFrame("brightness 1", HudCommands.brightnessFrame(1)) }) { Text("Bright 1%") }
            OutlinedButton(onClick = { vm.sendRawFrame("brightness 5", HudCommands.brightnessFrame(5)) }) { Text("Bright 5%") }
        }

        Caption(
            "Keep-alive probe: send the arrow + remaining-time buttons a few times, then stop and " +
                "watch how long the HUD keeps them on screen. M2 will rotate fields to keep it alive.",
        )
    }
}

@Composable
private fun RawSendCard(vm: ReconViewModel) {
    SectionCard("⑤ Raw sender") {
        var hex by remember { mutableStateOf("") }
        var fullFrame by remember { mutableStateOf(false) }
        OutlinedTextField(
            value = hex,
            onValueChange = { hex = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (fullFrame) "Full wire packet (hex)" else "Payload (hex)") },
            placeholder = { Text(if (fullFrame) "10 7B 0A 04 …" else "01 01 00 04") },
            minLines = 2,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = fullFrame,
                    role = Role.Checkbox,
                    onValueChange = { fullFrame = it },
                )
                .semantics(mergeDescendants = true) {},
        ) {
            Checkbox(checked = fullFrame, onCheckedChange = null)
            Text("Paste as complete wire packet (skip framing)", Modifier.padding(start = 8.dp).weight(1f))
        }
        Button(onClick = {
            val bytes = HudProtocol.fromHex(hex)
            when {
                bytes == null -> vm.logging.status("raw send: invalid hex")
                fullFrame -> vm.sendRawFrame("raw frame", bytes)
                else -> vm.sendPayload("raw payload", bytes)
            }
        }) { Text("Send") }
    }
}

@Composable
private fun PacketLogList(log: List<LogEntry>) {
    val scroll = rememberScrollState()
    Column(Modifier.heightIn(max = 320.dp).verticalScroll(scroll)) {
        // The sink already keeps the last 300 entries newest-first; cap again defensively so
        // the debug LogCard and the release DiagnosticsCard render exactly the same rows.
        log.take(300).forEach { e ->
            Text(
                buildString {
                    append(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(e.timeMs)))
                    append("  ").append(e.desc)
                    if (e.hex.isNotEmpty()) append("\n").append(e.hex)
                },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogCard(
    vm: ReconViewModel,
    log: List<LogEntry>,
    lastExport: String?,
    exportBusy: Boolean,
    exportError: String?,
) {
    SectionCard("⑥ Packet log (newest first)") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::exportRecon, enabled = !exportBusy) {
                Text(if (exportBusy) "Exporting…" else "Export recon zip")
            }
            OutlinedButton(onClick = vm::clearLog, enabled = !exportBusy) { Text("Clear log") }
        }
        lastExport?.let { Caption(it) }
        exportError?.let { NoticeText(it) }
        Caption(
            "Clear log empties the on-screen list and truncates filesDir/hud-packets.log. " +
                "The export includes real route data (street names, ETAs, notification extras) and " +
                "goes to Downloads — delete it when no longer needed.",
        )
        PacketLogList(log)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DumpCard(
    vm: ReconViewModel,
    dumps: List<NavDumpRecord>,
    maneuverRender: String?,
    exportBusy: Boolean,
) {
    var confirmClear by remember { mutableStateOf(false) }
    SectionCard("⑦ Notification dumps (Google Maps)") {
        Caption(
            "Every Maps/Maps-GO navigation notification is captured with its extras + arrow icon. " +
                "Run a real navigation in EN/PL/DE, metric + imperial — this becomes the parser " +
                "fixture corpus and fresh arrow templates for YOUR Maps version.",
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::renderManeuvers) { Text("Render maneuver icons") }
            OutlinedButton(onClick = { confirmClear = true }, enabled = !exportBusy) {
                Text("Clear dumps")
            }
        }
        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text("Clear notification dumps?") },
                text = {
                    Text(
                        "Deletes dumps.jsonl and every captured icon PNG from app storage. " +
                            "This cannot be undone.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClear = false
                        vm.clearDumps()
                    }) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
                },
            )
        }
        maneuverRender?.let { Caption("Maneuver render: $it") }
        Text("${dumps.size} captured", style = MaterialTheme.typography.labelLarge)
        dumps.take(12).forEach { r ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(r.timeMs)),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    if (r.removed) StatusBadge("REMOVED", warning = true)
                    if (r.iconFile != null) {
                        StatusBadge("icon ${r.iconW}×${r.iconH}")
                    }
                }
                Text(r.title ?: "(no title)", style = MaterialTheme.typography.bodyMedium)
                r.subText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                r.iconResName?.let {
                    Text("icon: $it", style = MaterialTheme.typography.labelSmall)
                }
                r.iconDiag?.let {
                    Text(it.take(160), style = MaterialTheme.typography.labelSmall)
                }
                Text(
                    "group=${r.group ?: "-"} · pkg=${r.pkg.substringAfterLast('.')}",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        Caption(
            "Files: filesDir/nav-dumps/ (dumps.jsonl + icon_*.png) and filesDir/hud-packets.log — " +
                "use “Export recon zip” or adb pull. Captured records contain real route data; " +
                "“Clear dumps” deletes them from the app.",
        )
    }
}

/**
 * Release diagnostics (BuildConfig.DEV_TOOLS == false): gives on-device access to the packet
 * log and captured notification dumps without exposing the heavy M0 tools. It reuses the same
 * stores and [ReconViewModel.exportRecon] as the debug LogCard/DumpCard; debug builds keep
 * those cards in dev mode and never compose this one, so the log UI is never duplicated.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnosticsCard(
    vm: ReconViewModel,
    log: List<LogEntry>,
    dumps: List<NavDumpRecord>,
    lastExport: String?,
    exportBusy: Boolean,
    exportError: String?,
) {
    var confirmClearDumps by remember { mutableStateOf(false) }
    SectionCard(stringResource(R.string.section_diagnostics)) {
        Caption(stringResource(R.string.diagnostics_caption))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::exportRecon, enabled = !exportBusy) {
                Text(
                    stringResource(
                        if (exportBusy) R.string.btn_exporting else R.string.btn_export_diagnostics,
                    ),
                )
            }
            OutlinedButton(onClick = vm::clearLog, enabled = !exportBusy) {
                Text(stringResource(R.string.btn_clear_log))
            }
            OutlinedButton(onClick = { confirmClearDumps = true }, enabled = !exportBusy) {
                Text(stringResource(R.string.btn_clear_dumps))
            }
        }
        lastExport?.let { Caption(it) }
        exportError?.let { NoticeText(it) }
        Text(
            stringResource(R.string.diagnostics_dumps_count, dumps.size),
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            stringResource(R.string.diagnostics_log_heading),
            style = MaterialTheme.typography.titleSmall,
        )
        if (log.isEmpty()) {
            Caption(stringResource(R.string.diagnostics_log_empty))
        } else {
            PacketLogList(log)
        }
        if (confirmClearDumps) {
            AlertDialog(
                onDismissRequest = { confirmClearDumps = false },
                title = { Text(stringResource(R.string.diagnostics_clear_dumps_title)) },
                text = { Text(stringResource(R.string.diagnostics_clear_dumps_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClearDumps = false
                        vm.clearDumps()
                    }) { Text(stringResource(R.string.btn_delete)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClearDumps = false }) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveCard(
    vm: ReconViewModel,
    state: NavState?,
    cat: Boolean,
    catWords: Boolean,
    catNineLives: Boolean,
    catNoM: Boolean,
    speedOn: Boolean,
    speedKmh: Int?,
    etaMode: Boolean,
    catSounds: Boolean,
    catSoundStatus: String?,
    catGreeting: Boolean,
    permissionNotice: String?,
    dev: Boolean,
) {
    // FINE + COARSE requested together (Android 12+ ignores a FINE-only request on some
    // releases — field notes). The VM enables speed only on a precise grant; an
    // approximate-only or denied result keeps the switch off and surfaces a message.
    val speedLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        vm.onLocationPermissionsResult(result, enableSpeed = true)
    }
    // Field report 2026-12-15: "tap to stop" on the face of the button was noise and
    // the cat switches were scattered down the card — one window now holds the whole
    // cat corner, and the master switch turns every other switch off with it.
    var catCorner by remember { mutableStateOf(false) }
    SectionCard(sectionTitle("⑧", R.string.section_live_nav)) {
        Button(
            onClick = { catCorner = true },
            colors = ButtonDefaults.buttonColors(
                containerColor =
                    if (cat) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceVariant,
                contentColor =
                    if (cat) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        ) {
            Text(stringResource(if (cat) R.string.cat_mode_button_on else R.string.cat_mode_button))
        }
        if (catCorner) {
            AlertDialog(
                onDismissRequest = { catCorner = false },
                confirmButton = {
                    TextButton(onClick = { catCorner = false }) { Text(stringResource(R.string.btn_done)) }
                },
                title = { Text(stringResource(R.string.cat_corner_title)) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        SwitchRow(
                            label = stringResource(R.string.cat_mode_switch),
                            checked = cat,
                            // Master switch (1.3): OFF stops all cat text/greeting/9:99 and
                            // persists; sub-switch values are kept for when it is turned on.
                            onChange = { on -> if (on) vm.catModeOn() else vm.catModeOff() },
                        )
                        SwitchRow(
                            label = stringResource(R.string.cat_words_switch),
                            checked = catWords,
                            onChange = vm::setCatWords,
                            enabled = cat,
                        )
                        SwitchRow(
                            label = stringResource(R.string.cat_ninelives_switch),
                            checked = catNineLives,
                            onChange = vm::setCatNineLives,
                            enabled = cat && catWords,
                        )
                        // The remaining cat features live under the Cat mode master too:
                        // grey them out when it is OFF (values are kept for when it returns).
                        SwitchRow(
                            label = stringResource(R.string.cat_nom_switch),
                            checked = catNoM,
                            onChange = vm::setCatNoM,
                            enabled = cat,
                        )
                        SwitchRow(
                            label = stringResource(R.string.cat_sounds_switch),
                            checked = catSounds,
                            onChange = vm::setCatSounds,
                            enabled = cat,
                        )
                        SwitchRow(
                            label = stringResource(R.string.cat_greeting_switch),
                            checked = catGreeting,
                            onChange = vm::setCatGreeting,
                            enabled = cat,
                        )
                        Caption(stringResource(R.string.cat_meow_test_caption))
                        OutlinedButton(onClick = vm::testCatSound) {
                            Text(stringResource(R.string.btn_meow_test))
                        }
                        // In-app diagnostic, dev-only: a phone without adb/logcat (the
                        // tester's) can still report why the meow did or didn't happen.
                        if (dev) catSoundStatus?.let { Caption(stringResource(R.string.cat_last_meow, it)) }
                        Caption(stringResource(R.string.cat_corner_caption))
                    }
                },
            )
        }
        SwitchRow(
            label = if (speedKmh != null) {
                stringResource(R.string.speed_from_gps_value, speedKmh)
            } else {
                stringResource(R.string.speed_from_gps)
            },
            checked = speedOn,
            onChange = { on ->
                if (!on) {
                    vm.setSpeedOn(false)
                } else if (vm.hasFineLocation()) {
                    vm.setSpeedOn(true)
                } else {
                    speedLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                    )
                }
            },
        )
        permissionNotice?.let { NoticeText(it) }
        SwitchRow(stringResource(R.string.eta_clock_switch), etaMode, vm::setEtaMode)
        if (speedOn && speedKmh == null) {
            val conn by vm.connection.collectAsStateWithLifecycle()
            Caption(
                stringResource(
                    if (conn.startsWith("connected")) R.string.speed_waiting_fix else R.string.speed_off_no_hud,
                ),
            )
        }
        if (cat) {
            Caption(stringResource(R.string.cat_mode_active_caption))
        }
        if (state == null) {
            Caption(stringResource(R.string.live_no_state_caption))
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.recalc) {
                    StatusBadge(stringResource(R.string.live_recalc_badge), warning = true)
                }
                if (state.kind == ManeuverKind.ARRIVE) {
                    StatusBadge(stringResource(R.string.live_arrived_badge))
                }
            }
            val distanceText = state.distanceM?.let { meters ->
                if (meters >= 1000) {
                    stringResource(R.string.distance_km, meters / 1000.0)
                } else {
                    stringResource(R.string.distance_m, meters)
                }
            } ?: "—"
            val remainText = state.remainMin?.let {
                stringResource(R.string.duration_hm, it / 60, it % 60)
            } ?: "—"
            val remainDistText = state.remainDist?.let {
                stringResource(R.string.distance_decimal_unit, it, state.remainDistUnit.name.lowercase())
            } ?: "—"
            Text(
                stringResource(
                    R.string.live_state_arrow,
                    state.angle?.name?.replace("_", " ") ?: "—",
                    state.kind.name,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.live_state_to_turn, distanceText),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.live_state_remaining, remainText, remainDistText),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(
                    R.string.live_state_eta,
                    state.etaClock ?: "—",
                    state.street ?: "—",
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(
                    R.string.live_state_raw,
                    state.rawTitle ?: "—",
                    state.rawText ?: "—",
                    state.rawSub ?: "—",
                ),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun DevToolsCard(vm: ReconViewModel) {
    SectionCard("🛠 Dev tools") {
        OutlinedButton(onClick = vm::simulateNav) { Text("Simulate nav 🚗") }
        Caption("Dev-only: sim-nav moved here from Live nav in the 2026-12-14 cleanup.")
        val mock by vm.mockGpsRunning.collectAsStateWithLifecycle()
        val mockStatus by vm.mockGpsStatus.collectAsStateWithLifecycle()
        // Whole row toggles: the thumb alone is a small target and a label tap
        // that does nothing reads as a dead switch (field report 2026-12-15).
        SwitchRow("Mock GPS square loop 🛰", mock, vm::setMockGps)
        if (mockStatus != null) {
            Caption("Mock GPS: $mockStatus")
        }
        Caption(
            "Dev-only virtual drive: 400 m loop at 15 km/h — walks Maps through the " +
                "turn-approach notification shapes, the speed push and the watchdog on the " +
                "bench. If the system refuses, pick GarminHudLink as the mock location app " +
                "in developer options.",
        )
    }
}

@Composable
private fun AboutCard(
    dev: Boolean,
    devTools: Boolean,
    onDev: (Boolean) -> Unit,
    onRunSetupWizard: () -> Unit,
) {
    val context = LocalContext.current
    val versionName = remember { appVersionName(context) }
    SectionCard(stringResource(R.string.section_about)) {
        Caption(stringResource(R.string.about_summary))
        // The Development-mode switch only exists in debug builds; release users never see it.
        if (devTools) {
            SwitchRow(stringResource(R.string.about_dev_mode_switch), dev, onDev)
            Caption(stringResource(R.string.about_dev_mode_caption))
        }
        Caption(stringResource(R.string.about_steps))
        // Replay the 4-step wizard without clearing app data (existing installs / testing).
        OutlinedButton(onClick = onRunSetupWizard) {
            Text(stringResource(R.string.btn_run_setup_wizard))
        }
        if (dev) {
            // Dev-only procedure (debug builds only) — intentionally left in English.
            Caption(
                "M0 recon procedure: 1. Grant notification access + Bluetooth permissions.  " +
                    "2. Pair the Garmin HUD / HUD+ in system Bluetooth settings.  " +
                    "3. Connect on Home (or in Setup).  " +
                    "4. Run the framing matrix (Test 1+2) — note which profile paints an arrow.  " +
                    "5. Work down the matrix, noting every response (or non-response).  " +
                    "6. Drive with Google Maps in EN/PL/DE while the dumper records.  " +
                    "7. Export the recon zip and send it back — that unlocks M1–M3.",
            )
        }
        Caption(stringResource(R.string.about_disclaimer, versionName))
        Caption(stringResource(R.string.about_credits))
        Caption(stringResource(R.string.about_cat_credits))
    }
}
