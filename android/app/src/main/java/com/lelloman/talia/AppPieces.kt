package com.lelloman.talia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.lelloman.lellodesign.*

// Pieces LelloDesign leaves to the app, drawn with its shapes, roles and depth.

/** True where LelloScaffold shows its sidebar: the primary action then sits in the header. */
@Composable
@ReadOnlyComposable
internal fun wideLayout(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 760.dp

/** True when the window is too narrow for the text size to put words side by side, so they stack. */
@Composable
@ReadOnlyComposable
internal fun tightLayout(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() / fontScale } < 340.dp

/** Page gutters, for lists and dashboards that cannot sit in a LelloWorkspace. */
@Composable
@ReadOnlyComposable
internal fun pageGutter() = if (wideLayout()) LelloDimensions.workspaceGutter else LelloDimensions.workspaceGutterMobile

/** A bordered panel of full-width rows; unlike LelloList its rows need not be clickable. */
@Composable
internal fun <T> PanelRows(items: List<T>, modifier: Modifier = Modifier, row: @Composable ColumnScope.(T) -> Unit) {
    val inset = if (wideLayout()) 20.dp else 16.dp
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column {
            items.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.fillMaxWidth().heightIn(min = LelloDimensions.dataRowHeightTouch).padding(horizontal = inset, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) { row(item) }
            }
        }
    }
}

/** Draws one row of a lazy list as part of a single LelloDesign panel: its edge, corners and divider. */
@Composable
internal fun Modifier.panelRow(first: Boolean, last: Boolean): Modifier {
    val palette = LocalLelloPalette.current
    val edge = palette["border-subtle"]
    val radius = LelloDimensions.radiusPanel
    val shape = when {
        first && last -> MaterialTheme.shapes.medium
        first -> RoundedCornerShape(topStart = radius, topEnd = radius)
        last -> RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
        else -> RectangleShape
    }
    return clip(shape).background(palette["surface"]).drawWithContent {
        drawContent()
        // The panel outline, extended past this row wherever the panel continues.
        val line = 1.dp.toPx(); val corner = radius.toPx()
        val top = if (first) line / 2 else -corner * 2
        val bottom = if (last) size.height - line / 2 else size.height + corner * 2
        drawRoundRect(edge, Offset(line / 2, top), Size(size.width - line, bottom - top), CornerRadius(corner - line / 2), Stroke(line))
        if (!first) drawLine(edge, Offset(0f, line / 2), Offset(size.width, line / 2), line)
    }
}

/** The round icon of LelloState for a screen that waits for something other than data, such as sign-in. */
@Composable
internal fun StateIcon(icon: ImageVector) {
    val palette = LocalLelloPalette.current
    Box(Modifier.size(LelloDimensions.illustrationWidth).background(palette["neutral"], CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(24.dp), tint = palette["text-muted"])
    }
}

/** A dialog at elevation level 2, without Material's tonal tint. */
@Composable
internal fun TaliaDialog(title: String, onDismiss: () -> Unit, confirm: @Composable () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    modifier = Modifier.lelloShadow(LelloElevation.level2, MaterialTheme.shapes.large),
    shape = MaterialTheme.shapes.large,
    containerColor = LocalLelloPalette.current["surface-raised"],
    tonalElevation = 0.dp,
    title = { Text(title) },
    text = content,
    confirmButton = confirm,
    dismissButton = { LelloTextButton(onDismiss) { Text("Cancel") } },
)

/** Solid red, only for the confirm button of a destructive dialog. */
@Composable
internal fun DangerButton(onClick: () -> Unit, label: String) = Button(
    onClick,
    Modifier.heightIn(min = LelloDimensions.controlHeight),
    shape = CircleShape,
    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
) { Text(label) }

/** Lines the words of a LelloTextButton up with the text above it. */
internal fun Modifier.alignTextButton(): Modifier = offset(x = (-18).dp)
