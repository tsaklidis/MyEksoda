package io.eksoda.feature.scan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.eksoda.core.designsystem.component.TooltipIconButton
import io.eksoda.core.designsystem.theme.EksodaTheme
import kotlinx.coroutines.delay

@Composable
fun ScanRoute(
    onClose: () -> Unit,
    onShowImports: () -> Unit,
    onViewReceipt: (String) -> Unit,
    onAddManual: () -> Unit = {},
    viewModel: ScanViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val vibration = rememberScanVibration()
    val sound = rememberScanSound()
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                ScanEffect.Saved -> {
                    vibration.play()
                    sound.play()
                }
            }
        }
    }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let { viewModel.onEvent(ScanEvent.PhotoPicked(it)) } }

    ScanScreen(
        state = state,
        onEvent = viewModel::onEvent,
        onClose = onClose,
        onDone = if (state.sentCount > 0) onShowImports else onClose,
        onShowImports = onShowImports,
        onViewReceipt = onViewReceipt,
        onPickPhoto = {
            photoPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onAddManual = onAddManual,
    )
}

/** The camera screen. */
@Composable
fun ScanScreen(
    state: ScanUiState,
    onEvent: (ScanEvent) -> Unit,
    onClose: () -> Unit,
    onDone: () -> Unit,
    onShowImports: () -> Unit,
    onViewReceipt: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onAddManual: () -> Unit = {},
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var asked by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        asked = true
    }
    // The user opened the scanner to scan: ask at once instead of after one more tap.
    LaunchedEffect(Unit) {
        if (!hasPermission && !asked) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    // Granted in the system settings meanwhile (or revoked): check again on return.
    LifecycleResumeEffect(Unit) {
        hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    var torchAvailable by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (hasPermission) {
                ScanCamera(
                    torchOn = state.torchOn,
                    onTorchAvailable = { torchAvailable = it },
                    onQrCode = { onEvent(ScanEvent.CodeScanned(it)) },
                )
                Viewfinder(modifier = Modifier.align(Alignment.Center))
            } else {
                CameraRationale(
                    denied = asked,
                    onAllow = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    onOpenSettings = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null),
                            ),
                        )
                    },
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                TopBar(
                    torchOn = state.torchOn,
                    torchAvailable = hasPermission && torchAvailable,
                    onTorch = { onEvent(ScanEvent.TorchToggled) },
                    onClose = onClose,
                    onShowImports = onShowImports,
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (state.readingPhoto) {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }
                    FeedbackChip(
                        feedback = state.feedback,
                        onView = onViewReceipt,
                        onShown = { onEvent(ScanEvent.FeedbackShown) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    )
                }
                BottomBar(
                    state = state,
                    onEvent = onEvent,
                    onPickPhoto = onPickPhoto,
                    onAddManual = onAddManual,
                    onDone = onDone,
                )
            }
        }
    }

    if (state.pasteOpen) {
        PasteLinkDialog(
            onImport = { onEvent(ScanEvent.LinkPasted(it)) },
            onDismiss = { onEvent(ScanEvent.PasteDismissed) },
        )
    }
}

/**
 * Close, and on the other side the flashlight (when the camera has one) and the imports. The
 * icon-only buttons have tooltips; Imports is spelled out.
 */
@Composable
private fun TopBar(
    torchOn: Boolean,
    torchAvailable: Boolean,
    onTorch: () -> Unit,
    onClose: () -> Unit,
    onShowImports: () -> Unit,
) {
    // Over the camera picture: white, whatever the theme.
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TooltipIconButton(Icons.Default.Close, stringResource(R.string.scan_close), onClose)
            Spacer(Modifier.weight(1f))
            if (torchAvailable) {
                TooltipIconButton(
                    icon = if (torchOn) Icons.Default.FlashlightOff else Icons.Default.FlashlightOn,
                    label = stringResource(
                        if (torchOn) R.string.scan_torch_off else R.string.scan_torch_on,
                    ),
                    onClick = onTorch,
                )
            }
            TextButton(
                onClick = onShowImports,
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            ) {
                Icon(
                    Icons.Default.History,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.scan_imports))
            }
        }
    }
}

@Composable
private fun Viewfinder(modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(260.dp)
                .border(BorderStroke(3.dp, Color.White), RoundedCornerShape(24.dp)),
        )
        Text(
            text = stringResource(R.string.scan_hint),
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(top = 16.dp)
                .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun CameraRationale(
    denied: Boolean,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.scan_camera_rationale),
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        if (denied) {
            Text(
                text = stringResource(R.string.scan_camera_denied),
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        Button(onClick = onAllow) { Text(stringResource(R.string.scan_camera_allow)) }
        // After "Don't allow" twice Android stops asking; the setting is the only way back.
        if (denied) {
            TextButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.scan_camera_settings), color = Color.White)
            }
        }
    }
}

/**
 * The other ways in, each with its name under its icon (icons alone did not say what they do),
 * and Done across the width.
 */
@Composable
private fun BottomBar(
    state: ScanUiState,
    onEvent: (ScanEvent) -> Unit,
    onPickPhoto: () -> Unit,
    onAddManual: () -> Unit,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ScanAction(
                icon = Icons.Default.ContentPaste,
                label = stringResource(R.string.scan_paste),
                onClick = { onEvent(ScanEvent.PasteOpened) },
                modifier = Modifier.weight(1f),
            )
            ScanAction(
                icon = Icons.Default.PhotoLibrary,
                label = stringResource(R.string.scan_photo),
                onClick = onPickPhoto,
                enabled = !state.readingPhoto,
                modifier = Modifier.weight(1f),
            )
            // No receipt to scan (cash at a kiosk, a market stall): enter the expense by hand.
            ScanAction(
                icon = Icons.Default.EditNote,
                label = stringResource(R.string.scan_manual),
                onClick = onAddManual,
                modifier = Modifier.weight(1f),
            )
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(
                if (state.sentCount > 0) {
                    stringResource(R.string.scan_done_count, state.sentCount)
                } else {
                    stringResource(R.string.scan_done)
                },
            )
        }
    }
}

/** An icon in a round tile with its name under it, the whole of it one button. */
@Composable
private fun ScanAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .background(Color.White.copy(alpha = TILE_ALPHA), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.White)
        }
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

private const val TILE_ALPHA = 0.16f
private const val DISABLED_ALPHA = 0.38f

/** Slides up after each submission; stays longer when it offers "View". */
@Composable
private fun FeedbackChip(
    feedback: ImportFeedback?,
    onView: (String) -> Unit,
    onShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(feedback.visibleMillis())
            onShown()
        }
    }
    // The last feedback stays drawn while the chip fades out; without it the chip would be
    // empty during the exit animation and vanish at once.
    var shown by remember { mutableStateOf(feedback) }
    if (feedback != null) shown = feedback
    AnimatedVisibility(
        visible = feedback != null,
        enter = slideInVertically { it },
        exit = fadeOut(),
        modifier = modifier,
    ) {
        val current = shown ?: return@AnimatedVisibility
        // Errors in Material's error colors; everything else on the neutral inset color.
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = if (current.isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                EksodaTheme.colors.inset
            },
            contentColor = if (current.isError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                EksodaTheme.colors.ink
            },
            border = BorderStroke(
                1.dp,
                if (current.isError) Color.Transparent else EksodaTheme.colors.line,
            ),
        ) {
            Row(
                modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = feedbackText(current),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 8.dp).weight(1f, fill = false),
                )
                if (current is ImportFeedback.AlreadyImported) {
                    TextButton(onClick = { onView(current.receiptId) }) {
                        Text(stringResource(R.string.feedback_view))
                    }
                }
            }
        }
    }
}

/** "That QR code isn't a receipt" shows for 2 seconds. */
private const val SHORT_FEEDBACK_MILLIS = 2_000L
private const val FEEDBACK_MILLIS = 4_000L
private const val FEEDBACK_WITH_ACTION_MILLIS = 6_000L

private fun ImportFeedback.visibleMillis(): Long = when (this) {
    ImportFeedback.NotAReceipt -> SHORT_FEEDBACK_MILLIS
    is ImportFeedback.AlreadyImported -> FEEDBACK_WITH_ACTION_MILLIS
    else -> FEEDBACK_MILLIS
}

@Composable
private fun PasteLinkDialog(onImport: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.paste_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.paste_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onImport(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.paste_import))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.scan_cancel)) }
        },
    )
}
