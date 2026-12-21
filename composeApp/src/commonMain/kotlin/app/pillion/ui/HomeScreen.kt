package app.pillion.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pillion.resources.Res
import app.pillion.resources.app_icon
import org.jetbrains.compose.resources.painterResource
import app.pillion.core.MirrorState
import app.pillion.core.CastMode
import app.pillion.core.UpdateInfo

@Composable
internal fun HomeScreen(
    state: MirrorState,
    bikeName: String,
    update: UpdateInfo?,
    onOpenSettings: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    castMode: CastMode = CastMode.NONE,
    showDash: Boolean = false,
    dashReady: Boolean = false,
    onStartDash: () -> Unit = {},
    onStopDash: () -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        NavBar(onOpenSettings)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (update != null) {
                    Spacer(Modifier.height(8.dp))
                    UpdateReminder(update.version, onClick = onOpenSettings)
                }
                Spacer(Modifier.height(16.dp))
                // Shown so a screenshot/video tells which head-unit path (Bluetooth vs USB) is active.
                BikeHeader(bikeName)
                Spacer(Modifier.height(28.dp))
                if (state is MirrorState.Idle) {
                    ConnectGuide()
                } else {
                    IosSectionHeader("Status")
                    IosGroup {
                        Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                            StatusDisplay(state)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        PrimaryButton(state, onStart, onStop, castMode, CastMode.MIRROR, "Mirror screen", standalone = !showDash)
        if (showDash) {
            Spacer(Modifier.height(10.dp))
            Text(
                if (dashReady) "Virtual Display" else "Set up Virtual Display in Settings",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            PrimaryButton(state, onStartDash, onStopDash, castMode, CastMode.DASH, "Virtual Display", dashReady)
        }
    }
}

@Composable
private fun NavBar(onOpenSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IosLargeTitle("Waypoint", Modifier.weight(1f))
        IosIconButton(onClick = onOpenSettings) {
            Icon(
                Icons.Outlined.Settings,
                contentDescription = "Settings",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
private fun BikeHeader(bikeName: String) {
    IosGroup {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = IosRowPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(Res.drawable.app_icon),
                contentDescription = "Waypoint",
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(11.dp)),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Navigation on your bike's dash", style = MaterialTheme.typography.titleMedium)
                Text(
                    bikeName.ifEmpty { "No motorcycle selected" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun UpdateReminder(version: String, onClick: () -> Unit) {
    IosGroup {
        IosRow(
            title = "Update available",
            subtitle = version,
            onClick = onClick,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun StatusDisplay(state: MirrorState) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        when (state) {
            MirrorState.Idle -> Unit
            MirrorState.Connecting -> {
                IosActivityIndicator(size = 30.dp)
                Spacer(Modifier.height(16.dp))
                Text("Connecting to dash…", style = MaterialTheme.typography.titleMedium)
            }
            is MirrorState.Streaming -> {
                Text(
                    formatFps(state.fps),
                    fontSize = 64.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "fps",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "mirroring • ${state.kbPerFrame} KB per frame",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MirrorState.Broadcasting -> {
                StatusDot(MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(14.dp))
                Text("Broadcasting", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Open Waze or Google Maps — it's on your dash.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            is MirrorState.Error -> {
                StatusDot(MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(14.dp))
                Text("Disconnected", style = MaterialTheme.typography.titleMedium)
                Text(
                    state.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(Modifier.size(12.dp).clip(CircleShape).background(color))
}

@Composable
private fun ConnectGuide() {
    val steps = listOf(
        "Pair your phone with the bike in your Bluetooth settings (one time only).",
        "Mount the phone in landscape and turn on auto-rotate, so the map fills the dash.",
        "On the bike, switch the dash to Navigation mode.",
        "Tap Start mirroring, then choose \"Entire screen\" and allow capture.",
        "Open Waze or Google Maps — it appears on your dash.",
    )
    IosSectionHeader("Before you ride")
    IosGroup {
        steps.forEachIndexed { index, step ->
            if (index > 0) IosSeparator(inset = IosRowPadding + 40.dp)
            StepRow(index + 1, step)
        }
    }
}

@Composable
private fun StepRow(number: Int, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = IosRowPadding, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(
            modifier = Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        Spacer(Modifier.size(12.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PrimaryButton(
    state: MirrorState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    castMode: CastMode,
    buttonMode: CastMode,
    label: String,
    available: Boolean = true,
    standalone: Boolean = false,
) {
    val active = if (standalone) state is MirrorState.Connecting || state is MirrorState.Streaming || state is MirrorState.Broadcasting else castMode == buttonMode
    IosButton(
        text = if (active) "Stop $label" else "Start $label",
        onClick = if (active) onStop else onStart,
        enabled = active || (available && castMode == CastMode.NONE),
        style = if (active) IosButtonStyle.Destructive else IosButtonStyle.Filled,
    )
}

private fun formatFps(fps: Double): String {
    val rounded = (fps * 10).toInt()
    return "${rounded / 10}.${rounded % 10}"
}
