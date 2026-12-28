package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.ui.LockGuardUiState
import com.example.ui.components.ChecklistRowCard
import com.example.ui.components.EventThumbnailCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatMetricTile

@Composable
fun DashboardScreen(
    state: LockGuardUiState,
    onToggleProtection: (Boolean) -> Unit,
    onRequestCameraPermission: () -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onOpenEmailSettings: () -> Unit,
    onRunTestCapture: () -> Unit,
    onOpenAlerts: () -> Unit,
    onEventClick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val previewHero = if (LocalInspectionMode.current) painterResource(R.drawable.img_shield_hero) else null
    val previewEmpty = if (LocalInspectionMode.current) painterResource(R.drawable.img_empty_alerts) else null

    val isPaused = !state.settings.protectionEnabled
    val targetStatusColor = when {
        isPaused -> MaterialTheme.colorScheme.error
        state.isFullyArmed -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.secondary
    }
    val targetStatusContainer = when {
        isPaused -> MaterialTheme.colorScheme.errorContainer
        state.isFullyArmed -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val statusColor by animateColorAsState(
        targetValue = targetStatusColor,
        animationSpec = spring(),
        label = "status_color"
    )
    val statusContainer by animateColorAsState(
        targetValue = targetStatusContainer,
        animationSpec = spring(),
        label = "status_container"
    )
    val statusLabel = when {
        isPaused -> stringResource(R.string.status_paused)
        state.isFullyArmed -> stringResource(R.string.status_armed)
        else -> stringResource(R.string.status_setup_needed)
    }
    val statusIcon = when {
        isPaused -> Icons.Rounded.PauseCircle
        state.isFullyArmed -> Icons.Rounded.VerifiedUser
        else -> Icons.Rounded.WarningAmber
    }
    val statusSubtitle = when {
        isPaused -> stringResource(R.string.status_paused_subtitle)
        state.isFullyArmed -> stringResource(R.string.status_armed_subtitle)
        else -> stringResource(R.string.status_setup_subtitle)
    }
    val toggleCd = stringResource(R.string.cd_toggle_protection)

    val pulseTransition = rememberInfiniteTransition(label = "shield_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_scale"
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.5f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_alpha"
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Shield Status Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(
                    width = 1.dp,
                    color = statusColor.copy(alpha = if (isPaused) 0.5f else 0.45f)
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 216.dp)
                ) {
                    AsyncImage(
                        model = R.drawable.img_shield_hero,
                        contentDescription = stringResource(R.string.cd_hero_banner),
                        placeholder = previewHero,
                        error = previewHero,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .matchParentSize()
                            .alpha(if (isPaused) 0.45f else 1f)
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = if (isPaused) 0.94f else 0.90f),
                                        MaterialTheme.colorScheme.background.copy(alpha = if (isPaused) 0.78f else 0.58f),
                                        MaterialTheme.colorScheme.background.copy(alpha = if (isPaused) 0.62f else 0.30f)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        // Top Row: Brand Title + Status Badge (generous horizontal breathing room)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = statusContainer.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = statusIcon,
                                        contentDescription = null,
                                        tint = statusColor,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = statusLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColor,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        // Middle Row: Tappable Shield Emblem + Status Copy
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .clickable(
                                        role = Role.Switch,
                                        onClick = { onToggleProtection(isPaused) }
                                    )
                                    .semantics { contentDescription = toggleCd },
                                contentAlignment = Alignment.Center
                            ) {
                                if (state.isFullyArmed) {
                                    Box(
                                        modifier = Modifier
                                            .size(58.dp)
                                            .scale(pulseScale)
                                            .alpha(pulseAlpha)
                                            .border(
                                                width = 2.dp,
                                                color = statusColor,
                                                shape = CircleShape
                                            )
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(statusContainer)
                                        .border(1.5.dp, statusColor, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = when {
                                            isPaused -> Icons.Rounded.PauseCircle
                                            state.isFullyArmed -> Icons.Rounded.Shield
                                            else -> Icons.Rounded.Security
                                        },
                                        contentDescription = null,
                                        tint = statusColor,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        isPaused -> "Shield Paused"
                                        state.isFullyArmed -> "Device Protected"
                                        else -> "Finish Setup"
                                    },
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = statusSubtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Bottom Row: Crisp Full-Width Pause / Resume Protection Button
                        Surface(
                            onClick = { onToggleProtection(isPaused) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isPaused) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isPaused) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("protection_toggle")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                    contentDescription = null,
                                    tint = if (isPaused) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        if (isPaused) R.string.action_resume_protection
                                        else R.string.action_pause_protection
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isPaused) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // Primary CTA Button: Run Test Capture
        item {
            Button(
                onClick = onRunTestCapture,
                enabled = !state.isCapturing,
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("run_test_capture_button")
            ) {
                if (state.isCapturing) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.action_capturing),
                        style = MaterialTheme.typography.labelLarge
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.action_test_capture),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        // Quick Metrics Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatMetricTile(
                    value = state.totalCaptures.toString(),
                    label = stringResource(R.string.stat_captures),
                    accentColor = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                StatMetricTile(
                    value = state.intruderCount.toString(),
                    label = stringResource(R.string.stat_intruders),
                    accentColor = if (state.intruderCount > 0) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                StatMetricTile(
                    value = state.emailsSentCount.toString(),
                    label = stringResource(R.string.stat_emailed),
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Protection Readiness Checklist
        item {
            SectionHeader(title = stringResource(R.string.checklist_title))
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChecklistRowCard(
                    icon = Icons.Rounded.CameraAlt,
                    title = stringResource(R.string.check_camera_title),
                    subtitle = stringResource(R.string.check_camera_desc),
                    isReady = state.permissions.cameraGranted,
                    actionLabel = stringResource(R.string.action_grant),
                    tag = "checklist_camera",
                    onClick = onRequestCameraPermission
                )
                ChecklistRowCard(
                    icon = Icons.Rounded.AdminPanelSettings,
                    title = stringResource(R.string.check_admin_title),
                    subtitle = stringResource(R.string.check_admin_desc),
                    isReady = state.permissions.adminActive,
                    actionLabel = stringResource(R.string.action_enable),
                    tag = "checklist_device_admin",
                    onClick = onRequestDeviceAdmin
                )
                ChecklistRowCard(
                    icon = Icons.Rounded.NotificationsActive,
                    title = stringResource(R.string.check_notif_title),
                    subtitle = stringResource(R.string.check_notif_desc),
                    isReady = state.permissions.notificationsGranted,
                    actionLabel = stringResource(R.string.action_grant),
                    isOptional = true,
                    tag = "checklist_notifications",
                    onClick = onRequestNotifications
                )
                ChecklistRowCard(
                    icon = Icons.Rounded.Email,
                    title = stringResource(R.string.check_email_title),
                    subtitle = if (state.settings.isEmailConfigured) {
                        "Alerting ${state.settings.effectiveRecipient}"
                    } else {
                        "Connect your Gmail in one tap (no password needed)"
                    },
                    isReady = state.settings.isEmailConfigured,
                    actionLabel = "Connect",
                    tag = "checklist_email",
                    onClick = onOpenEmailSettings
                )
                ChecklistRowCard(
                    icon = Icons.Rounded.LocationOn,
                    title = "Location Name",
                    subtitle = when {
                        !state.settings.includeLocationEnabled -> "Turned off in Capture Rules"
                        state.permissions.locationGranted && state.permissions.gpsEnabled ->
                            "Included automatically while GPS is ON"
                        state.permissions.locationGranted && !state.permissions.gpsEnabled ->
                            "Permission granted — GPS is currently OFF"
                        else -> "Adds place name to alerts only when GPS is ON"
                    },
                    isReady = state.permissions.locationGranted && state.permissions.gpsEnabled,
                    actionLabel = if (state.permissions.locationGranted && !state.permissions.gpsEnabled) {
                        "TURN ON"
                    } else {
                        "GRANT"
                    },
                    isOptional = true,
                    tag = "checklist_location",
                    onClick = onRequestLocationPermission
                )
            }
        }

        // Recent Activity
        item {
            SectionHeader(
                title = stringResource(R.string.recent_alerts_title),
                actionText = if (state.events.isNotEmpty()) stringResource(R.string.action_view_all) else null,
                onActionClick = onOpenAlerts
            )
        }

        if (state.events.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AsyncImage(
                            model = R.drawable.img_empty_alerts,
                            contentDescription = stringResource(R.string.cd_empty_shield),
                            placeholder = previewEmpty,
                            error = previewEmpty,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth(0.68f)
                                .aspectRatio(4f / 3f)
                                .clip(RoundedCornerShape(16.dp))
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = stringResource(R.string.empty_alerts_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.empty_alerts_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(state.events.take(3), key = { it.id }) { event ->
                EventThumbnailCard(
                    event = event,
                    onClick = { onEventClick(event.id) }
                )
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}
