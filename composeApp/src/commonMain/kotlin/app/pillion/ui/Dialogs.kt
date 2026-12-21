package app.pillion.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.pillion.core.UpdateInfo

/** Shown on every launch — a safety acknowledgement for experimental, ride-time software. */
@Composable
internal fun ExperimentalDialog(onDismiss: () -> Unit) {
    IosAlert(
        onDismissRequest = onDismiss,
        title = "Experimental software",
        message = "Waypoint is experimental and provided as-is — use it entirely at your own risk. " +
            "Set your route before you ride and keep your eyes on the road; never interact " +
            "with your phone while moving. Not affiliated with, or endorsed by, Yamaha or Garmin.",
        actions = listOf(IosAlertAction("I understand", bold = true, onClick = onDismiss)),
    )
}

/** Shown once per launch when a newer release is available. */
@Composable
internal fun UpdateDialog(update: UpdateInfo, onUpdate: () -> Unit, onDismiss: () -> Unit) {
    IosAlert(
        onDismissRequest = onDismiss,
        title = "Update available",
        message = "Waypoint ${update.version} is available.",
        actions = listOf(
            IosAlertAction("Later", onClick = onDismiss),
            IosAlertAction("Get update", bold = true, onClick = onUpdate),
        ),
    ) {
        if (update.notes.isNotBlank()) {
            Text(
                update.notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
            )
        }
    }
}
