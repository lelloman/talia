package com.lelloman.talia.dashboard.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.lelloman.lellodesign.LelloDimensions
import com.lelloman.lellodesign.LelloOutlinedButton
import com.lelloman.lellodesign.LelloSegmentedControl
import com.lelloman.lellodesign.LelloSegmentedOption
import com.lelloman.lellodesign.LelloSlider
import com.lelloman.lellodesign.LelloTextStyles
import com.lelloman.lellodesign.LocalLelloPalette
import org.json.JSONObject

/** Renderer callback: the ViewModel action named by a node, the node ID and the event value. */
typealias DashboardEvent = (action: String, target: String, value: Any?) -> Unit

private val LocalInCard = staticCompositionLocalOf { false }

/** Renders a resolved contract v1 tree with LelloDesign. Unknown node types are rejected by the shared validator. */
@Composable
fun DashboardContent(tree: JSONObject, onEvent: DashboardEvent, modifier: Modifier = Modifier) {
    Box(modifier) { Node(tree, onEvent, Modifier.fillMaxWidth()) }
}

private fun JSONObject.props(): JSONObject = optJSONObject("props") ?: JSONObject()
private fun JSONObject.kids(): List<JSONObject> = optJSONArray("children")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
private fun JSONObject.length(key: String): Dp? = optString(key).takeIf { it.endsWith("dp") || it.endsWith("px") }?.dropLast(2)?.toFloatOrNull()?.dp
private fun JSONObject.action(key: String): String? = optJSONObject(key)?.optString("action")?.ifEmpty { null }

@Composable
private fun tone(name: String): Color {
    val palette = LocalLelloPalette.current
    return when (name) {
        "muted" -> palette["text-secondary"]
        "success" -> palette["success"]
        "warning" -> palette["warning"]
        "error" -> palette["error"]
        else -> palette["text"]
    }
}

/** Layout children stretch like the web flex column; compact controls keep their intrinsic width. */
private fun stretches(node: JSONObject) = node.optString("type") !in setOf("Button", "Status", "SegmentedControl")

@Composable
private fun Node(node: JSONObject, onEvent: DashboardEvent, modifier: Modifier = Modifier, role: TextRole = TextRole.Plain) {
    val p = node.props()
    if (p.optString("visibility") == "collapsed") return
    var m = modifier
    if (p.optString("visibility") == "hidden") m = m.alpha(0f)
    when (p.optString("width")) { "fill" -> m = m.fillMaxWidth(); "auto", "" -> Unit; else -> p.length("width")?.let { m = m.width(it) } }
    when (p.optString("height")) { "fill" -> m = m.fillMaxHeight(); "auto", "" -> Unit; else -> if (node.optString("type") != "Chart") p.length("height")?.let { m = m.height(it) } }
    when (node.optString("type")) {
        "Column", "Scroll" -> Container(node, onEvent, m)
        "Row" -> RowNode(node, onEvent, m, role)
        "Grid" -> GridNode(node, onEvent, m)
        "Text" -> TextNode(node, m, role)
        "Status" -> StatusNode(node, m)
        "Chart" -> DashboardChart(p, m)
        "Meter" -> MeterNode(p, m)
        "Button" -> ButtonNode(node, onEvent, m)
        "SegmentedControl" -> Segmented(node, onEvent, m)
        "Slider" -> SliderNode(node, onEvent, m)
        "Switch" -> SwitchNode(node, onEvent, m)
    }
}

/** [FigureLabel] names the metric below it in the same card; [CardTitle] titles any other card. */
private enum class TextRole { Plain, CardTitle, FigureLabel, RowLead, RowValue }

@Composable
private fun Surface(node: JSONObject, modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    val p = node.props()
    val inner = Modifier.padding(p.length("padding") ?: 0.dp)
    if (p.optString("surface") == "card") {
        val palette = LocalLelloPalette.current
        Surface(modifier, shape = MaterialTheme.shapes.medium, color = palette["surface"],
            border = BorderStroke(1.dp, palette["border-subtle"])) {
            CompositionLocalProvider(LocalInCard provides true) { content(inner) }
        }
    } else content(modifier.then(inner))
}

@Composable
private fun Container(node: JSONObject, onEvent: DashboardEvent, modifier: Modifier) {
    val card = node.props().optString("surface") == "card"
    val heading = if (node.kids().any { it.props().optString("variant") == "metric" }) TextRole.FigureLabel else TextRole.CardTitle
    Surface(node, modifier) { inner ->
        Column(inner, verticalArrangement = Arrangement.spacedBy(node.props().length("gap") ?: 0.dp)) {
            node.kids().forEachIndexed { index, child ->
                Node(child, onEvent, if (stretches(child)) Modifier.fillMaxWidth() else Modifier,
                    if (card && index == 0) heading else TextRole.Plain)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RowNode(node: JSONObject, onEvent: DashboardEvent, modifier: Modifier, heading: TextRole) {
    val inCard = LocalInCard.current
    val gap = node.props().length("gap") ?: 0.dp
    Surface(node, modifier) { inner ->
        FlowRow(inner, horizontalArrangement = if (inCard) Arrangement.SpaceBetween else Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            var texts = 0
            node.kids().forEach { child ->
                val caption = child.props().optString("variant") == "caption"
                val role = if (inCard && child.optString("type") == "Text" && !caption) {
                    texts++
                    when { texts > 1 -> TextRole.RowValue; heading != TextRole.Plain -> heading; else -> TextRole.RowLead }
                } else TextRole.Plain
                Node(child, onEvent, Modifier, role)
            }
        }
    }
}

@Composable
private fun GridNode(node: JSONObject, onEvent: DashboardEvent, modifier: Modifier) {
    val p = node.props()
    val columns = p.optInt("columns", 1).coerceAtLeast(1)
    val gap = p.length("gap") ?: 0.dp
    val children = node.kids().filter { it.props().optString("visibility") != "collapsed" }
    Surface(node, modifier) { inner ->
        Column(inner, verticalArrangement = Arrangement.spacedBy(gap)) {
            children.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { Node(it, onEvent, Modifier.weight(1f).fillMaxHeight()) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun TextNode(node: JSONObject, modifier: Modifier, role: TextRole) {
    val p = node.props()
    val text = p.opt("text")?.toString().orEmpty()
    if (text.isEmpty()) return
    val variant = p.optString("variant", "body")
    val toneName = p.optString("tone", "neutral")
    val type = MaterialTheme.typography
    // Serif headline* styles belong to page and dialog titles; everything in a dashboard is Inter.
    var style = when (variant) {
        "heading" -> type.titleLarge
        // A muted metric is a word such as "Unavailable", not a figure.
        "metric" -> if (toneName == "muted") type.titleLarge.copy(lineHeight = 38.sp)
            else type.titleLarge.copy(fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = (-0.02).em, fontFeatureSettings = "tnum")
        "caption" -> LelloTextStyles.caption
        else -> type.bodyLarge
    }
    var color = tone(toneName)
    if (variant == "body") when (role) {
        TextRole.CardTitle -> { style = type.titleMedium; color = tone(if (toneName == "muted") "neutral" else toneName) }
        TextRole.FigureLabel -> { style = type.bodyMedium; color = tone(if (toneName == "neutral") "muted" else toneName) }
        TextRole.RowLead -> style = style.copy(fontWeight = FontWeight.Medium)
        TextRole.RowValue -> style = style.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
        TextRole.Plain -> Unit
    }
    Text(text, modifier.semantics {
        if (variant == "heading") heading()
        p.optString("label").ifEmpty { null }?.let { contentDescription = it }
    }, color = color, style = style)
}

@Composable
private fun StatusNode(node: JSONObject, modifier: Modifier) {
    val p = node.props()
    val text = p.opt("text")?.toString().orEmpty()
    if (text.isEmpty()) return
    val toneName = p.optString("tone", "neutral")
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val palette = LocalLelloPalette.current
    val inCard = LocalInCard.current
    // A muted status in a card is a message about the action above it, so it carries no dot.
    if (inCard && toneName == "muted") {
        Text(text, modifier.then(live), color = palette["text-secondary"], style = LelloTextStyles.caption)
        return
    }
    // LelloStatus's dot and word, but the text may wrap: authors put whole sentences here.
    val dot = when (toneName) { "success", "warning", "error" -> palette["$toneName-border"]; else -> palette["border-control"] }
    Row(modifier.then(live), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.padding(top = 5.dp).size(8.dp).background(dot, CircleShape))
        Text(text, color = palette["text"], style = LelloTextStyles.caption)
    }
}

@Composable
private fun MeterNode(p: JSONObject, modifier: Modifier) {
    val palette = LocalLelloPalette.current
    val min = p.optDouble("min", 0.0); val max = p.optDouble("max", 100.0)
    val unavailable = p.has("unavailable")
    val fraction = if (unavailable || max <= min) 0f else ((p.optDouble("value", min) - min) / (max - min)).toFloat().coerceIn(0f, 1f)
    val fill = when (p.optString("tone")) {
        "warning", "error", "success" -> palette["${p.optString("tone")}-border"]
        "muted" -> palette["border-control"]; else -> palette["primary"]
    }
    Box(modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(palette["neutral"])
        .semantics {
            contentDescription = p.optString("label")
            if (!unavailable) progressBarRangeInfo = ProgressBarRangeInfo(p.optDouble("value", min).toFloat(), min.toFloat()..max.toFloat())
            else stateDescription = "Unavailable"
        }) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(CircleShape).background(fill))
    }
}

@Composable
private fun ButtonNode(node: JSONObject, onEvent: DashboardEvent, modifier: Modifier) {
    val p = node.props()
    val action = p.action("onClick")
    LelloOutlinedButton(onClick = { action?.let { onEvent(it, node.getString("id"), null) } }, modifier = modifier.semantics {
        p.optString("label").ifEmpty { null }?.let { contentDescription = it }
    }, enabled = p.optBoolean("enabled", true) && action != null) { Text(p.optString("text")) }
}

@Composable
private fun Segmented(node: JSONObject, onEvent: DashboardEvent, modifier: Modifier) {
    val options = node.kids()
    // Authors choose the number of options; a long row scrolls instead of clipping its labels.
    Box(modifier.horizontalScroll(rememberScrollState())) {
        LelloSegmentedControl(
            options = options.map { option ->
                val p = option.props()
                LelloSegmentedOption(option.getString("id"), p.optString("text"), p.optString("label").ifEmpty { null },
                    p.optBoolean("enabled", true) && p.action("onClick") != null)
            },
            selected = options.firstOrNull { it.props().optBoolean("selected") }?.getString("id").orEmpty(),
            onSelected = { id ->
                options.firstOrNull { it.getString("id") == id }?.props()?.takeIf { !it.optBoolean("selected") }?.action("onClick")?.let { onEvent(it, id, null) }
            },
            label = node.props().optString("label"),
        )
    }
}

@Composable
private fun SliderNode(node: JSONObject, onEvent: DashboardEvent, modifier: Modifier) {
    val p = node.props()
    val action = p.action("onChange")
    val min = p.optDouble("min").toFloat(); val max = p.optDouble("max").toFloat()
    val step = p.optDouble("step", 1.0).toFloat()
    var value by remember(p.optDouble("value")) { mutableFloatStateOf(p.optDouble("value").toFloat()) }
    LelloSlider(value = value, onValueChange = { value = (min + Math.round((it - min) / step) * step).coerceIn(min, max) },
        label = p.optString("label"), modifier = modifier, enabled = p.optBoolean("enabled", true) && action != null,
        valueRange = min..max, onValueChangeFinished = { action?.let { onEvent(it, node.getString("id"), value.toDouble()) } })
}

@Composable
private fun SwitchNode(node: JSONObject, onEvent: DashboardEvent, modifier: Modifier) {
    val p = node.props()
    val action = p.action("onChange")
    val enabled = p.optBoolean("enabled", true) && action != null
    Row(modifier.heightIn(min = LelloDimensions.controlHeightTouch).clickable(enabled = enabled) { action?.let { onEvent(it, node.getString("id"), !p.optBoolean("value")) } }
        .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Text(p.optString("label"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = p.optBoolean("value"), onCheckedChange = null, enabled = enabled)
    }
}
