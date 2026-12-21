package app.pillion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBackIosNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

/** iOS system green (switch "on" track). */
private val IosGreen = Color(0xFF34C759)

/** iOS-style press feedback: a grey highlight over the pressed row instead of the Android ripple. */
internal object IosHighlight : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = HighlightNode(interactionSource)
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 0
}

private class HighlightNode(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
    private var pressed = false

    override fun onAttach() {
        coroutineScope.launch {
            var presses = 0
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> presses++
                    is PressInteraction.Release, is PressInteraction.Cancel -> presses = (presses - 1).coerceAtLeast(0)
                }
                if ((presses > 0) != pressed) {
                    pressed = presses > 0
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (pressed) drawRect(Color(0xFF8E8E93).copy(alpha = 0.22f))
    }
}

/** Grey uppercase header above an inset-grouped section (like iPhone Settings). */
@Composable
internal fun IosSectionHeader(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
    )
}

/** Grey explanatory text under an inset-grouped section. */
@Composable
internal fun IosSectionFooter(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
    )
}

/** Inset-grouped section: white rounded block on the grey grouped background. Rows pad themselves
 *  horizontally ([IosRowPadding]) so the press highlight covers the full row width. */
@Composable
internal fun IosGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface),
        content = content,
    )
}

/** Horizontal inset of row content inside an [IosGroup]. */
internal val IosRowPadding = 16.dp

/** Hairline row separator inside an [IosGroup], inset from the leading edge like iOS. */
@Composable
internal fun IosSeparator(inset: Dp = IosRowPadding) {
    Box(Modifier.padding(start = inset).fillMaxWidth().height(0.5.dp).background(MaterialTheme.colorScheme.outline))
}

/** Navigation-bar back button: blue chevron + label. */
@Composable
internal fun IosBackButton(label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.ArrowBackIosNew,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/** Large bold page title (iOS "large title"). */
@Composable
internal fun IosLargeTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.headlineLarge, modifier = modifier)
}

internal enum class IosButtonStyle { Filled, Tinted, Destructive }

/** iOS button: filled / tinted / destructive, large (50 dp, full width) or small (capsule). */
@Composable
internal fun IosButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: IosButtonStyle = IosButtonStyle.Filled,
    enabled: Boolean = true,
    small: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val (container, content) = when {
        !enabled -> colors.surfaceVariant to colors.onSurfaceVariant
        style == IosButtonStyle.Filled -> colors.primary to colors.onPrimary
        style == IosButtonStyle.Tinted -> colors.primaryContainer to colors.primary
        else -> colors.error to colors.onError
    }
    val shape = if (small) CircleShape else RoundedCornerShape(12.dp)
    Box(
        modifier
            .then(if (small) Modifier.height(34.dp) else Modifier.fillMaxWidth().height(50.dp))
            .clip(shape)
            .background(container)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (pressed) 0.6f else 1f)
            .padding(horizontal = if (small) 14.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = if (small) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
            color = content,
        )
    }
}

/** Plain blue text button (iOS borderless). */
@Composable
internal fun IosTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (pressed) 0.4f else 1f)
            .padding(vertical = 10.dp, horizontal = 8.dp),
    )
}

/** Borderless icon button that dims while pressed. */
@Composable
internal fun IosIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier
            .size(44.dp)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (!enabled) 0.3f else if (pressed) 0.4f else 1f),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** iOS toggle switch (green when on). */
@Composable
internal fun IosSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val track by animateColorAsState(if (checked) IosGreen else MaterialTheme.colorScheme.surfaceVariant)
    val knobOffset by animateDpAsState(if (checked) 22.dp else 2.dp)
    Box(
        Modifier
            .size(width = 51.dp, height = 31.dp)
            .clip(CircleShape)
            .background(track)
            .toggleable(
                value = checked,
                onValueChange = onCheckedChange,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = null,
                indication = null,
            )
            .alpha(if (enabled) 1f else 0.5f),
    ) {
        Box(
            Modifier
                .offset(x = knobOffset, y = 2.dp)
                .size(27.dp)
                .shadow(2.dp, CircleShape)
                .background(Color.White, CircleShape),
        )
    }
}

/** iOS segmented control. */
@Composable
internal fun IosSegmentedControl(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.surfaceVariant)
            .padding(2.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (selected) Modifier.shadow(1.dp, RoundedCornerShape(7.dp)).background(colors.secondaryContainer, RoundedCornerShape(7.dp))
                        else Modifier,
                    )
                    .clip(RoundedCornerShape(7.dp))
                    .clickable(interactionSource = null, indication = null, role = Role.Tab) { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = colors.onSurface,
                )
            }
        }
    }
}

/** iOS slider: thin track, blue fill, white round thumb. [steps] = values between the ends, as in Material. */
@Composable
internal fun IosSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val onChange by rememberUpdatedState(onValueChange)
    val span = valueRange.endInclusive - valueRange.start
    val fraction = if (span > 0f) ((value - valueRange.start) / span).coerceIn(0f, 1f) else 0f
    val thumb = 28.dp
    val thumbPx = with(LocalDensity.current) { thumb.toPx() }
    var widthPx by remember { mutableFloatStateOf(1f) }
    var dragX by remember { mutableFloatStateOf(0f) }

    fun valueAt(x: Float): Float {
        val usable = (widthPx - thumbPx).coerceAtLeast(1f)
        var f = ((x - thumbPx / 2f) / usable).coerceIn(0f, 1f)
        if (steps > 0) {
            val intervals = steps + 1
            f = (f * intervals).roundToInt().toFloat() / intervals
        }
        return valueRange.start + f * span
    }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(enabled, valueRange, steps) {
                if (enabled) detectTapGestures { onChange(valueAt(it.x)) }
            }
            .draggable(
                orientation = Orientation.Horizontal,
                enabled = enabled,
                state = rememberDraggableState { delta ->
                    dragX += delta
                    onChange(valueAt(dragX))
                },
                onDragStarted = { start ->
                    dragX = start.x
                    onChange(valueAt(dragX))
                },
            )
            .alpha(if (enabled) 1f else 0.5f),
        contentAlignment = Alignment.CenterStart,
    ) {
        val travel = maxWidth - thumb
        Canvas(Modifier.fillMaxWidth().height(4.dp).padding(horizontal = thumb / 2)) {
            val radius = CornerRadius(size.height / 2f)
            drawRoundRect(colors.surfaceVariant, cornerRadius = radius)
            drawRoundRect(colors.primary, size = Size(size.width * fraction, size.height), cornerRadius = radius)
        }
        Box(
            Modifier
                .offset(x = travel * fraction)
                .size(thumb)
                .shadow(3.dp, CircleShape)
                .background(Color.White, CircleShape),
        )
    }
}

/** iOS activity indicator (rotating spokes). */
@Composable
internal fun IosActivityIndicator(modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val transition = rememberInfiniteTransition()
    val step by transition.animateFloat(
        initialValue = 0f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 800, easing = LinearEasing)),
    )
    Canvas(modifier.size(size).rotate(step.toInt() * 45f)) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val outer = this.size.minDimension / 2f
        val inner = outer * 0.45f
        val stroke = outer * 0.2f
        for (i in 0 until 8) {
            val angle = (i * 45.0 - 90.0) * PI / 180.0
            val dir = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            drawLine(
                color = color.copy(alpha = 0.25f + 0.75f * (i / 7f)),
                start = center + dir * inner,
                end = center + dir * (outer - stroke / 2f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** Small round page indicator dots (iOS page control). */
@Composable
internal fun IosPageDots(current: Int, count: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        repeat(count) { i ->
            Box(
                Modifier
                    .padding(horizontal = 4.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (i == current) 0.85f else 0.25f)),
            )
        }
    }
}

internal class IosAlertAction(
    val label: String,
    val bold: Boolean = false,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/** iOS alert: centred title and message, optional custom content, hairline-separated actions. */
@Composable
internal fun IosAlert(
    onDismissRequest: () -> Unit,
    title: String,
    actions: List<IosAlertAction>,
    message: String? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismissRequest) {
        Column(
            Modifier
                .width(290.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surface),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                if (message != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface,
                        textAlign = TextAlign.Center,
                    )
                }
                if (content != null) {
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.fillMaxWidth(), content = content)
                }
            }
            IosSeparator(inset = 0.dp)
            if (actions.size == 2) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    AlertActionCell(actions[0], Modifier.weight(1f))
                    Box(Modifier.width(0.5.dp).fillMaxHeight().background(colors.outline))
                    AlertActionCell(actions[1], Modifier.weight(1f))
                }
            } else {
                actions.forEachIndexed { i, action ->
                    if (i > 0) IosSeparator(inset = 0.dp)
                    AlertActionCell(action, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun AlertActionCell(action: IosAlertAction, modifier: Modifier) {
    Box(
        modifier.heightIn(min = 44.dp).clickable(onClick = action.onClick).padding(horizontal = 8.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            action.label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (action.bold) FontWeight.SemiBold else FontWeight.Normal,
            color = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
        )
    }
}

/** A tappable choice row with a blue check mark when selected (for lists inside [IosAlert]). */
@Composable
internal fun IosChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Row content helper: title + optional grey subtitle, with a trailing slot. */
@Composable
internal fun IosRow(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = IosRowPadding, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing()
    }
}
