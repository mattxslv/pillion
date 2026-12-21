package app.pillion.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pillion.core.AppInfo
import app.pillion.core.DashDpi
import app.pillion.core.DashMargins
import app.pillion.core.DashMarginColor
import app.pillion.core.DashApp
import app.pillion.core.DashResolution
import app.pillion.core.ThemeMode
import app.pillion.core.UpdateInfo
import app.pillion.resources.Res
import app.pillion.resources.app_icon
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun SettingsScreen(
    quality: Int,
    onQuality: (Int) -> Unit,
    maxFps: Int,
    onMaxFps: (Int) -> Unit,
    themeMode: ThemeMode,
    onThemeMode: (ThemeMode) -> Unit,
    dashSupported: Boolean = false,
    dashEnabled: Boolean = false,
    dashResolution: DashResolution = DashResolution.DEFAULT,
    onDashResolution: (DashResolution) -> Unit = {},
    dashDpi: Int = DashDpi.DEFAULT,
    onDashDpi: (Int) -> Unit = {},
    dashMargins: DashMargins = DashMargins(),
    onDashMargins: (DashMargins) -> Unit = {},
    dashMarginColor: DashMarginColor = DashMarginColor.Black,
    onDashMarginColor: (DashMarginColor) -> Unit = {},
    dashApps: List<DashApp> = emptyList(),
    selectedDashApp: String? = null,
    onDashApp: (String?) -> Unit = {},
    onSetUpDash: () -> Unit = {},
    onDisableDash: () -> Unit = {},
    bikeName: String = "",
    onChangeBike: () -> Unit = {},
    update: UpdateInfo?,
    onShareLogs: (() -> Unit)? = null,
    wifiSupported: Boolean = false,
    wifiEnabled: Boolean = false,
    wifiStatus: String? = null,
    onWifiEnabled: (Boolean) -> Unit = {},
    onWifiScan: () -> Unit = {},
    onBack: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    Column(
        modifier = Modifier.fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        IosBackButton("Waypoint", onBack)
        IosLargeTitle("Settings", Modifier.padding(top = 4.dp, bottom = 12.dp))

        if (update != null) {
            IosSectionHeader("Updates")
            IosGroup {
                IosRow(title = update.version, subtitle = "A new version is available") {
                    IosButton("Get", onClick = { uriHandler.openUri(update.url) }, small = true)
                }
                if (update.notes.isNotBlank()) {
                    IosSeparator()
                    Text(
                        update.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = IosRowPadding, vertical = 12.dp),
                    )
                }
            }
            SectionGap()
        }

        IosSectionHeader("Appearance")
        val themeOptions = listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark")
        IosSegmentedControl(
            labels = themeOptions.map { it.second },
            selectedIndex = themeOptions.indexOfFirst { it.first == themeMode }.coerceAtLeast(0),
            onSelect = { onThemeMode(themeOptions[it].first) },
        )

        SectionGap()
        IosSectionHeader("Motorcycle")
        IosGroup {
            IosRow(title = bikeName.ifEmpty { "Not selected" }, subtitle = "Head unit", onClick = onChangeBike) {
                Chevron()
            }
        }

        if (wifiSupported) {
            SectionGap()
            IosSectionHeader("Wi-Fi link (experimental)")
            IosGroup {
                IosRow(
                    title = "Connect over Wi-Fi",
                    subtitle = "Use the bike's Wi-Fi instead of the USB cable.",
                    onClick = { onWifiEnabled(!wifiEnabled) },
                ) {
                    IosSwitch(checked = wifiEnabled, onCheckedChange = onWifiEnabled)
                }
                IosSeparator()
                IosRow(title = "Scan bike Wi-Fi", subtitle = wifiStatus ?: "Not scanned yet", onClick = onWifiScan) {
                    ActionLabel("Scan")
                }
            }
            IosSectionFooter(
                "Join the bike's Wi-Fi in Android settings first (keep it connected even without internet). " +
                    "The dash is found automatically; scan only if it doesn't connect (takes a few minutes).",
            )
        }

        SectionGap()
        IosSectionHeader("Mirroring")
        IosGroup {
            SettingSlider("Image quality", "$quality", quality.toFloat(), 10f, 80f) { onQuality(it.roundToInt()) }
            IosSeparator()
            SettingSlider("Max frame rate", "$maxFps fps", maxFps.toFloat(), 1f, 15f, steps = 13) { onMaxFps(it.roundToInt()) }
        }
        IosSectionFooter(
            "Higher quality looks sharper but makes the picture less smooth. The FPS cap " +
                "saves battery and reduces heat.",
        )

        if (dashSupported) {
            SectionGap()
            IosSectionHeader("Dedicated dash display (experimental)")
            IosGroup {
                IosRow(
                    title = if (dashEnabled) "On" else "Off",
                    subtitle = "Keep your nav app on the dash with the phone screen off.",
                ) {
                    Spacer(Modifier.width(12.dp))
                    if (dashEnabled) {
                        IosButton("Disable", onClick = onDisableDash, style = IosButtonStyle.Tinted, small = true)
                    } else {
                        IosButton("Set up", onClick = onSetUpDash, small = true)
                    }
                }
                if (dashEnabled) {
                    IosSeparator()
                    LinkRow("Re-run setup (after a restart)") { onSetUpDash() }
                }
                IosSeparator()
                DashResolutionSelector(dashResolution, onDashResolution)
                IosSeparator()
                DashDpiSelector(dashDpi, onDashDpi)
                IosSeparator()
                PixelMarginSelector("Left margin", dashMargins.left, DashMargins.MAX_LEFT) { onDashMargins(dashMargins.copy(left = it)) }
                IosSeparator()
                PixelMarginSelector("Bottom margin", dashMargins.bottom, DashMargins.MAX_BOTTOM) { onDashMargins(dashMargins.copy(bottom = it)) }
                IosSeparator()
                MarginColorSelector(dashMarginColor, onDashMarginColor)
                IosSeparator()
                DashAppSelector(dashApps, selectedDashApp, onDashApp)
            }
            IosSectionFooter(
                "Casts the real app to the dash in landscape with the screen off. Run setup once " +
                    "while Wi-Fi is connected; after that it can start without Wi-Fi until restart.",
            )
        }

        SectionGap()
        IosSectionHeader("About")
        IosGroup {
            AppRow()
            IosSeparator()
            LinkRow("Source code") { uriHandler.openUri(REPO_URL) }
            IosSeparator()
            LinkRow("Report an issue") { uriHandler.openUri("$REPO_URL/issues") }
            IosSeparator()
            if (onShareLogs != null) {
                LinkRow("Share diagnostic logs") { onShareLogs() }
                IosSeparator()
            }
            LinkRow("Changelog") { uriHandler.openUri("$REPO_URL/blob/main/CHANGELOG.md") }
            IosSeparator()
            LinkRow("Third-party notices") { uriHandler.openUri("$REPO_URL/blob/main/THIRD-PARTY-NOTICES.md") }
        }

        Spacer(Modifier.height(28.dp))
        MadeByCredit { uriHandler.openUri("https://github.com/alexandrevega") }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SectionGap() {
    Spacer(Modifier.height(28.dp))
}

@Composable
private fun Chevron() {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
    )
}

@Composable
private fun ActionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SettingSlider(
    label: String,
    value: String,
    current: Float,
    min: Float,
    max: Float,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(start = IosRowPadding, end = IosRowPadding, top = 10.dp, bottom = 2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IosSlider(value = current, onValueChange = onChange, valueRange = min..max, steps = steps)
    }
}

@Composable
private fun StepperSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    minText: String,
    maxText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    decreaseDescription: String,
    increaseDescription: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    onSlide: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = IosRowPadding, end = IosRowPadding, top = 10.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(valueText, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IosIconButton(onClick = onDecrease, enabled = canDecrease) {
                Icon(Icons.Filled.Remove, contentDescription = decreaseDescription, tint = MaterialTheme.colorScheme.primary)
            }
            IosSlider(value = value, onValueChange = onSlide, valueRange = range, steps = steps, modifier = Modifier.weight(1f))
            IosIconButton(onClick = onIncrease, enabled = canIncrease) {
                Icon(Icons.Filled.Add, contentDescription = increaseDescription, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(minText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(maxText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DashDpiSelector(dpi: Int, onDpi: (Int) -> Unit) {
    val value = DashDpi.snap(dpi)
    StepperSlider(
        label = "DPI",
        valueText = "$value dpi",
        value = value.toFloat(),
        range = DashDpi.MIN.toFloat()..DashDpi.MAX.toFloat(),
        steps = (DashDpi.MAX - DashDpi.MIN) / DashDpi.STEP - 1,
        minText = "${DashDpi.MIN} dpi",
        maxText = "${DashDpi.MAX} dpi",
        canDecrease = value > DashDpi.MIN,
        canIncrease = value < DashDpi.MAX,
        decreaseDescription = "Decrease DPI by 10",
        increaseDescription = "Increase DPI by 10",
        onDecrease = { onDpi(DashDpi.snap(value - DashDpi.STEP)) },
        onIncrease = { onDpi(DashDpi.snap(value + DashDpi.STEP)) },
        onSlide = { onDpi(DashDpi.snap(it.roundToInt())) },
    )
}

@Composable
private fun PixelMarginSelector(label: String, px: Int, maximum: Int, onChange: (Int) -> Unit) {
    val value = px.coerceIn(0, maximum)
    StepperSlider(
        label = label,
        valueText = "$value px",
        value = value.toFloat(),
        range = 0f..maximum.toFloat(),
        steps = 0,
        minText = "0 px",
        maxText = "$maximum px",
        canDecrease = value > 0,
        canIncrease = value < maximum,
        decreaseDescription = "Decrease $label",
        increaseDescription = "Increase $label",
        onDecrease = { onChange((value - 1).coerceAtLeast(0)) },
        onIncrease = { onChange((value + 1).coerceAtMost(maximum)) },
        onSlide = { onChange(it.roundToInt().coerceIn(0, maximum)) },
    )
}

@Composable
private fun MarginColorSelector(selected: DashMarginColor, onSelect: (DashMarginColor) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    IosRow(title = "Margin color", subtitle = selected.label, onClick = { choosing = true }) { Chevron() }
    if (choosing) {
        IosAlert(
            onDismissRequest = { choosing = false },
            title = "Margin color",
            actions = listOf(IosAlertAction("Cancel", bold = true) { choosing = false }),
        ) {
            DashMarginColor.values().forEachIndexed { i, option ->
                if (i > 0) IosSeparator(inset = 0.dp)
                IosChoiceRow(option.label, selected == option) { onSelect(option); choosing = false }
            }
        }
    }
}

@Composable
private fun DashResolutionSelector(
    selected: DashResolution,
    onSelect: (DashResolution) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    IosRow(
        title = "Map layout size",
        subtitle = "${selected.label} — The image always fits the dashboard.",
        onClick = { choosing = true },
    ) { Chevron() }

    if (choosing) {
        IosAlert(
            onDismissRequest = { choosing = false },
            title = "Map layout size",
            actions = listOf(IosAlertAction("Cancel", bold = true) { choosing = false }),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DashResolution.values().forEachIndexed { index, option ->
                    if (index > 0) IosSeparator(inset = 0.dp)
                    IosChoiceRow(resolutionLabel(option), option == selected) {
                        onSelect(option)
                        choosing = false
                    }
                }
            }
        }
    }
}

private fun resolutionLabel(option: DashResolution): String = when (option) {
    DashResolution.Scale1 -> "${option.label} — Low detail · lower battery"
    DashResolution.Balanced -> "${option.label} — Recommended"
    DashResolution.Scale3 -> "${option.label} — High detail · higher battery"
    else -> option.label
}

@Composable
private fun DashAppSelector(
    apps: List<DashApp>,
    selectedPackage: String?,
    onSelect: (String?) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    val selected = apps.firstOrNull { it.packageName == selectedPackage }
    IosRow(
        title = "App to display",
        subtitle = selected?.label ?: if (selectedPackage != null) "Unavailable — select another app" else "Not selected",
        onClick = { choosing = true },
    ) { Chevron() }
    if (choosing) {
        IosAlert(
            onDismissRequest = { choosing = false },
            title = "App to display",
            message = if (apps.isEmpty()) "No launchable applications found." else null,
            actions = listOf(IosAlertAction("Cancel", bold = true) { choosing = false }),
        ) {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                apps.forEachIndexed { i, app ->
                    if (i > 0) IosSeparator(inset = 0.dp)
                    IosChoiceRow(app.label, app.packageName == selectedPackage) {
                        onSelect(app.packageName)
                        choosing = false
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRow() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = IosRowPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(Res.drawable.app_icon),
            contentDescription = "Waypoint",
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
        )
        Spacer(Modifier.width(14.dp))
        Column {
            Text("Waypoint", style = MaterialTheme.typography.titleMedium)
            Text(
                "Version ${AppInfo.VERSION}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LinkRow(title: String, onClick: () -> Unit) {
    IosRow(title = title, onClick = onClick) {
        Icon(
            Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun MadeByCredit(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Based on Pillion by ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "@alexandrevega",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
