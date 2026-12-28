package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R

enum class PermissionDisclosureType {
    CAMERA,
    DEVICE_ADMIN,
    LOCATION
}

@Composable
fun ProminentDisclosureDialog(
    type: PermissionDisclosureType,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val (icon, titleRes, bodyRes, bulletRes) = when (type) {
        PermissionDisclosureType.CAMERA -> DisclosureCopy(
            icon = Icons.Rounded.CameraAlt,
            titleRes = R.string.disclosure_camera_title,
            bodyRes = R.string.disclosure_camera_body,
            bulletRes = R.string.disclosure_camera_bullets
        )
        PermissionDisclosureType.DEVICE_ADMIN -> DisclosureCopy(
            icon = Icons.Rounded.AdminPanelSettings,
            titleRes = R.string.disclosure_admin_title,
            bodyRes = R.string.disclosure_admin_body,
            bulletRes = R.string.disclosure_admin_bullets
        )
        PermissionDisclosureType.LOCATION -> DisclosureCopy(
            icon = Icons.Rounded.LocationOn,
            titleRes = R.string.disclosure_location_title,
            bodyRes = R.string.disclosure_location_body,
            bulletRes = R.string.disclosure_location_bullets
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(bodyRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(bulletRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("disclosure_confirm_button")
            ) {
                Text(stringResource(R.string.action_allow_continue))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("disclosure_dismiss_button")
            ) {
                Text(stringResource(R.string.action_not_now))
            }
        }
    )
}

private data class DisclosureCopy(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val titleRes: Int,
    val bodyRes: Int,
    val bulletRes: Int
)

@Composable
fun PrivacyPolicyDialog(
    supportEmail: String,
    onContactSupport: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.PrivacyTip,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = stringResource(R.string.privacy_policy_title),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.privacy_policy_updated),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )

                PolicySection(
                    title = stringResource(R.string.privacy_section_data_title),
                    body = stringResource(R.string.privacy_section_data_body)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                PolicySection(
                    title = stringResource(R.string.privacy_section_storage_title),
                    body = stringResource(R.string.privacy_section_storage_body)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                PolicySection(
                    title = stringResource(R.string.privacy_section_permissions_title),
                    body = stringResource(R.string.privacy_section_permissions_body)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                PolicySection(
                    title = stringResource(R.string.privacy_section_control_title),
                    body = stringResource(R.string.privacy_section_control_body)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                PolicySection(
                    title = stringResource(R.string.privacy_section_contact_title),
                    body = stringResource(R.string.privacy_section_contact_body, supportEmail)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("privacy_close_button")
            ) {
                Text(stringResource(R.string.action_close))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onContactSupport,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("privacy_contact_button")
            ) {
                Text(stringResource(R.string.action_contact_support))
            }
        }
    )
}

@Composable
private fun PolicySection(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun DeleteAllCapturesDialog(
    eventCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.DeleteForever,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            }
        },
        title = {
            Text(
                text = stringResource(R.string.delete_all_title),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.delete_all_message, eventCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.delete_all_cloud_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_delete_all_button")
            ) {
                Text(stringResource(R.string.action_delete_all))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("cancel_delete_all_button")
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
