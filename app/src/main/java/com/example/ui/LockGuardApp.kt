package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.BuildConfig
import com.example.R
import com.example.billing.PlayBillingManager
import com.example.security.CrashLogger
import com.example.security.DeviceAdminHelper
import com.example.security.GmailOAuthSender
import com.example.security.GmailTokenResult
import com.example.ui.components.PermissionDisclosureType
import com.example.ui.components.ProminentDisclosureDialog
import com.example.ui.screens.AlertsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.EventDetailScreen
import com.example.ui.screens.SettingsScreen
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.launch

const val ROUTE_DASHBOARD = "dashboard"
const val ROUTE_ALERTS = "alerts"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_DETAIL = "event_detail/{eventId}"

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

private val TOP_DESTINATIONS = listOf(
    NavDestination(ROUTE_DASHBOARD, R.string.nav_shield, Icons.Rounded.Shield, Icons.Outlined.Shield, "nav_shield"),
    NavDestination(ROUTE_ALERTS, R.string.nav_alerts, Icons.Rounded.History, Icons.Outlined.History, "nav_alerts"),
    NavDestination(ROUTE_SETTINGS, R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
)

@Composable
fun LockGuardApp(vm: LockGuardViewModel = viewModel()) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by vm.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var lastCrashReport by remember { mutableStateOf(CrashLogger.readLastCrash(context)) }
    var pendingDisclosure by remember { mutableStateOf<PermissionDisclosureType?>(null) }
    val supportEmail = stringResource(R.string.support_email)

    lastCrashReport?.let { trace ->
        AlertDialog(
            onDismissRequest = {
                CrashLogger.clearLastCrash(context)
                lastCrashReport = null
            },
            title = { Text("Previous Crash Log") },
            text = {
                Text(
                    text = trace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(trace))
                        CrashLogger.clearLastCrash(context)
                        lastCrashReport = null
                        vm.showFeedback("Crash log copied.")
                    }
                ) {
                    Text("Copy & Dismiss")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        CrashLogger.clearLastCrash(context)
                        lastCrashReport = null
                    }
                ) {
                    Text("Dismiss")
                }
            }
        )
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        vm.refreshPermissions()
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        vm.refreshPermissions()
    }

    val deviceAdminLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        vm.refreshPermissions()
    }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        vm.refreshPermissions()
    }

    val gmailAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        try {
            val data = activityResult.data
            if (data == null) {
                vm.showFeedback("Google sign-in cancelled.", isError = false)
                return@rememberLauncherForActivityResult
            }
            val authResult = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken
            if (!token.isNullOrBlank()) {
                vm.onGmailAuthorized(token)
            } else {
                vm.showFeedback("No Gmail access token returned.", isError = true)
            }
        } catch (e: ApiException) {
            vm.showFeedback(GmailOAuthSender.formatApiError(e), isError = true)
        } catch (e: Exception) {
            vm.showFeedback(e.localizedMessage ?: "Gmail connection failed.", isError = true)
        }
    }

    val driveAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        val data = activityResult.data
        if (data == null) {
            vm.showFeedback("Google Drive permission cancelled.", isError = false)
            return@rememberLauncherForActivityResult
        }
        try {
            Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            vm.verifyDriveFolder()
        } catch (e: ApiException) {
            vm.showFeedback(GmailOAuthSender.formatApiError(e), isError = true)
        } catch (e: Exception) {
            vm.showFeedback(e.localizedMessage ?: "Drive permission failed.", isError = true)
        }
    }

    val launchConnectGmail: () -> Unit = {
        coroutineScope.launch {
            when (
                val res = GmailOAuthSender.authorizeSilentlyOrPrompt(
                    context = context,
                    scopes = GmailOAuthSender.gmailScopes
                )
            ) {
                is GmailTokenResult.Granted -> vm.onGmailAuthorized(res.accessToken)
                is GmailTokenResult.NeedsResolution -> {
                    val sender = res.result.pendingIntent?.intentSender
                    if (sender != null) {
                        gmailAuthLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    } else {
                        vm.showFeedback("Could not open Google account chooser.", isError = true)
                    }
                }
                is GmailTokenResult.Error -> vm.showFeedback(res.message, isError = true)
            }
        }
    }

    val launchSendGmailTest: () -> Unit = {
        coroutineScope.launch {
            val email = state.settings.connectedGmailEmail
            when (
                val res = GmailOAuthSender.authorizeSilentlyOrPrompt(
                    context = context,
                    scopes = GmailOAuthSender.gmailScopes,
                    accountEmail = email.takeIf { it.contains("@") }
                )
            ) {
                is GmailTokenResult.Granted -> vm.sendGmailTestEmail()
                is GmailTokenResult.NeedsResolution -> {
                    val sender = res.result.pendingIntent?.intentSender
                    if (sender != null) {
                        gmailAuthLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    } else {
                        vm.showFeedback("Please reconnect Gmail and tap Allow.", isError = true)
                    }
                }
                is GmailTokenResult.Error -> vm.showFeedback(res.message, isError = true)
            }
        }
    }

    val launchVerifyDrive: () -> Unit = {
        coroutineScope.launch {
            if (!state.isProActive) {
                vm.verifyDriveFolder()
                return@launch
            }
            val email = state.settings.connectedGmailEmail
            when (
                val res = GmailOAuthSender.authorizeSilentlyOrPrompt(
                    context = context,
                    scopes = GmailOAuthSender.driveScopes,
                    accountEmail = email.takeIf { it.contains("@") }
                )
            ) {
                is GmailTokenResult.Granted -> vm.verifyDriveFolder()
                is GmailTokenResult.NeedsResolution -> {
                    val sender = res.result.pendingIntent?.intentSender
                    if (sender != null) {
                        driveAuthLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    } else {
                        vm.showFeedback("Could not open Google Drive permission dialog.", isError = true)
                    }
                }
                is GmailTokenResult.Error -> vm.showFeedback(res.message, isError = true)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshPermissions()
                vm.refreshBilling()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.feedback?.id) {
        val msg = state.feedback ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = msg.text,
            duration = SnackbarDuration.Short
        )
        vm.clearFeedback()
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_DASHBOARD
    val isTopLevel = currentRoute in listOf(ROUTE_DASHBOARD, ROUTE_ALERTS, ROUTE_SETTINGS)

    val navigateTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    pendingDisclosure?.let { type ->
        ProminentDisclosureDialog(
            type = type,
            onDismiss = { pendingDisclosure = null },
            onConfirm = {
                pendingDisclosure = null
                when (type) {
                    PermissionDisclosureType.CAMERA -> {
                        cameraLauncher.launch(Manifest.permission.CAMERA)
                    }
                    PermissionDisclosureType.DEVICE_ADMIN -> {
                        if (!DeviceAdminHelper.isAdminActive(context)) {
                            deviceAdminLauncher.launch(DeviceAdminHelper.createActivateAdminIntent(context))
                        } else {
                            vm.refreshPermissions()
                        }
                    }
                    PermissionDisclosureType.LOCATION -> {
                        locationLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                Manifest.permission.ACCESS_FINE_LOCATION
                            )
                        )
                    }
                }
            }
        )
    }

    val requestCamera: () -> Unit = {
        pendingDisclosure = PermissionDisclosureType.CAMERA
    }

    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.refreshPermissions()
        }
    }

    val requestDeviceAdmin: () -> Unit = {
        if (!DeviceAdminHelper.isAdminActive(context)) {
            pendingDisclosure = PermissionDisclosureType.DEVICE_ADMIN
        } else {
            vm.refreshPermissions()
        }
    }

    val requestLocation: () -> Unit = {
        when {
            !state.permissions.locationGranted -> {
                pendingDisclosure = PermissionDisclosureType.LOCATION
            }
            !state.permissions.gpsEnabled -> {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                }.onFailure {
                    vm.showFeedback("Turn on Location/GPS from phone Settings.", isError = false)
                }
            }
            else -> vm.refreshPermissions()
        }
    }

    val openManageSubscription: () -> Unit = {
        val sku = PlayBillingManager.SUBSCRIPTION_ID_PRO
        val pkg = context.packageName
        val subIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/account/subscriptions?sku=$sku&package=$pkg")
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        runCatching { context.startActivity(subIntent) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://play.google.com/store/account/subscriptions")
                        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    )
                }.onFailure {
                    vm.showFeedback("Open Google Play Store > Subscriptions to manage your plan.", isError = false)
                }
            }
    }

    val contactSupport: () -> Unit = {
        val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:$supportEmail")
            putExtra(Intent.EXTRA_SUBJECT, "LockGuard Support v${BuildConfig.VERSION_NAME}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(emailIntent) }
            .onFailure {
                clipboard.setText(AnnotatedString(supportEmail))
                vm.showFeedback("Support email copied: $supportEmail", isError = false)
            }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    val isErr = state.feedback?.isError == true
                    Snackbar(
                        snackbarData = data,
                        containerColor = if (isErr) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (isErr) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            bottomBar = {
                if (!useRail && isTopLevel) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        TOP_DESTINATIONS.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTab(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail && isTopLevel) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets(0))
                    ) {
                        TOP_DESTINATIONS.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTab(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_DASHBOARD,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp)
                    ) {
                        composable(ROUTE_DASHBOARD) {
                            DashboardScreen(
                                state = state,
                                onToggleProtection = vm::setProtectionEnabled,
                                onRequestCameraPermission = requestCamera,
                                onRequestDeviceAdmin = requestDeviceAdmin,
                                onRequestNotifications = requestNotifications,
                                onRequestLocationPermission = requestLocation,
                                onOpenEmailSettings = { navigateTab(ROUTE_SETTINGS) },
                                onRunTestCapture = {
                                    if (!state.permissions.cameraGranted) {
                                        requestCamera()
                                    } else {
                                        vm.runTestCapture()
                                    }
                                },
                                onOpenAlerts = { navigateTab(ROUTE_ALERTS) },
                                onEventClick = { id -> navController.navigate("event_detail/$id") }
                            )
                        }

                        composable(ROUTE_ALERTS) {
                            AlertsScreen(
                                state = state,
                                onSelectFilter = vm::setFilter,
                                onEventClick = { id -> navController.navigate("event_detail/$id") }
                            )
                        }

                        composable(ROUTE_SETTINGS) {
                            SettingsScreen(
                                state = state,
                                onConnectGmail = launchConnectGmail,
                                onDisconnectGmail = vm::disconnectGmail,
                                onSendGmailTest = launchSendGmailTest,
                                onToggleDriveBackup = vm::setDriveBackupEnabled,
                                onToggleDebugDriveTest = vm::setDebugDriveTestEnabled,
                                onVerifyDriveFolder = launchVerifyDrive,
                                onUpgradePro = { vm.launchProPurchase(context.findActivity()) },
                                onRestorePurchases = vm::restorePurchases,
                                onManageSubscription = openManageSubscription,
                                onToggleProtection = vm::setProtectionEnabled,
                                onToggleAutoEmail = vm::setAutoEmailEnabled,
                                onToggleIncludeLocation = vm::setIncludeLocationEnabled,
                                onSetThreshold = vm::setFailedThreshold,
                                onSetUseFrontCamera = vm::setUseFrontCamera,
                                onRequestDeviceAdmin = requestDeviceAdmin,
                                onDeactivateDeviceAdmin = vm::deactivateDeviceAdmin,
                                onDeleteAllEvents = vm::deleteAllEvents,
                                onContactSupport = contactSupport
                            )
                        }

                        composable(
                            route = ROUTE_DETAIL,
                            arguments = listOf(navArgument("eventId") { type = NavType.LongType })
                        ) { entry ->
                            val eventId = entry.arguments?.getLong("eventId") ?: return@composable
                            val event = state.events.find { it.id == eventId }
                            if (event == null) {
                                LaunchedEffect(Unit) { navController.popBackStack() }
                            } else {
                                EventDetailScreen(
                                    event = event,
                                    isSendingEmail = state.isSendingEmail,
                                    isUploadingDrive = state.isUploadingDrive,
                                    isProActive = state.isProActive,
                                    recipientFallback = state.settings.effectiveRecipient,
                                    onBack = { navController.popBackStack() },
                                    onRetryEmail = { vm.retryEmailForEvent(event) },
                                    onUploadToDrive = { vm.uploadEventToDrive(event) },
                                    onUpgradePro = { vm.launchProPurchase(context.findActivity()) },
                                    onDelete = {
                                        vm.deleteEvent(event)
                                        navController.popBackStack()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
