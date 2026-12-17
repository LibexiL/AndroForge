package com.libexil.androforge.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libexil.androforge.LauncherViewModel
import com.libexil.androforge.data.ForgePalette
import com.libexil.androforge.data.Palettes
import kotlin.random.Random

/** What the studio was opened for: a new palette from [start], or editing a saved one. */
data class StudioRequest(val start: ForgePalette, val editing: String?)

/** One editable color of the palette. */
private class Slot(val key: String, val label: String, val get: (ForgePalette) -> String, val set: (ForgePalette, String) -> ForgePalette)

private fun ansiSlot(key: String, label: String, i: Int) = Slot(
    key, label,
    { p -> p.ansi.getOrElse(i) { p.accent } },
    { p, c ->
        // The bright twin (8 slots on) follows along, a little lighter.
        val list = p.ansi.toMutableList().apply { while (size < 16) add(p.accent) }
        list[i] = c
        list[i + 8] = Palettes.hex(androidx.core.graphics.ColorUtils.blendARGB(Palettes.parse(c), 0xFFFFFFFF.toInt(), 0.22f))
        p.copy(ansi = list)
    },
)

private fun gradSlot(i: Int) = Slot(
    "grad$i", "Gradient ${i + 1}",
    { p -> p.gradient.getOrElse(i) { p.accent } },
    { p, c -> p.copy(gradient = p.gradient.toMutableList().apply { while (size <= i) add(p.accent); this[i] = c }) },
)

private fun slotsFor(p: ForgePalette): List<Slot> = listOf(
    Slot("accent", "Accent", { it.accent }, { p, c -> p.copy(accent = c) }),
    Slot("accent2", "Accent 2", { it.accent2 }, { p, c -> p.copy(accent2 = c) }),
    Slot("bg", "Background", { it.background }, { p, c -> p.copy(background = c) }),
    Slot("surface", "Surface", { it.surface }, { p, c -> p.copy(surface = c) }),
    Slot("fg", "Text", { it.foreground }, { p, c -> p.copy(foreground = c) }),
    Slot("muted", "Muted text", { it.muted }, { p, c -> p.copy(muted = c) }),
) + p.gradient.indices.take(4).map(::gradSlot) + listOf(
    ansiSlot("red", "Red", 1), ansiSlot("green", "Green", 2), ansiSlot("yellow", "Yellow", 3),
    ansiSlot("blue", "Blue", 4), ansiSlot("magenta", "Magenta", 5), ansiSlot("cyan", "Cyan", 6),
)

private fun hsvOf(hex: String): FloatArray = FloatArray(3).also { android.graphics.Color.colorToHSV(Palettes.parse(hex), it) }
private fun hexOfHsv(h: Float, s: Float, v: Float): String = Palettes.hex(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))

/**
 * Make your own palette. The studio is a panel along the bottom: above it your real home screen,
 * dock, widgets, island and bar recolor live as you drag through colors.
 */
@Composable
fun PaletteStudio(vm: LauncherViewModel, req: StudioRequest) {
    var draft by remember(req) { mutableStateOf(req.start.copy(name = req.editing ?: req.start.name.let { if (it.startsWith("My ")) it else "My palette" })) }
    var name by remember(req) { mutableStateOf(req.editing ?: "My palette") }
    var slotKey by remember { mutableStateOf("accent") }
    val slots = slotsFor(draft)
    val slot = slots.firstOrNull { it.key == slotKey } ?: slots.first()
    // Everything in AndroForge (home, dock, island, bar) draws with the draft while the studio is open.
    LaunchedEffect(draft) { Palettes.previewOverride.value = draft }
    DisposableEffect(Unit) { onDispose { Palettes.previewOverride.value = null } }

    val pal = remember(draft) { Pal(draft) }
    // Studio's own chrome stays neutral so you judge the palette, not the editor.
    val panel = Color(0xF2121216)
    val ink = Color.White

    var hsv by remember(slotKey, req) { mutableStateOf(hsvOf(slot.get(draft))) }
    fun setHsv(h: Float, s: Float, v: Float) {
        hsv = floatArrayOf(h, s, v)
        draft = slot.set(draft, hexOfHsv(h, s, v))
    }
    fun setHex(hex: String) {
        hsv = hsvOf(hex)
        draft = slot.set(draft, Palettes.hex(Palettes.parse(hex)))
    }

    val appear by animateFloatAsState(1f, label = "studio")
    Box(Modifier.fillMaxSize()) {
        // Taps above the panel do nothing (the home screen there is the preview).
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } })
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer { translationY = (1f - appear) * 400f }
                .shadow(24.dp, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(panel)
                .navigationBarsPadding()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            // Header: name, cancel, save
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Cancel", color = ink.copy(alpha = 0.7f), fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { vm.closeStudio() }.padding(horizontal = 10.dp, vertical = 8.dp),
                )
                BasicTextField(
                    value = name,
                    onValueChange = { name = it.take(32) },
                    singleLine = true,
                    textStyle = TextStyle(color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                    cursorBrush = SolidColor(pal.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                )
                Text(
                    "Save", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(pal.accent)
                        .clickable { vm.savePalette(draft.copy(name = name.trim().ifEmpty { "My palette" }), req.editing) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Text(
                "Your home screen above updates live as you pick.",
                color = ink.copy(alpha = 0.45f), fontSize = 11.5.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
            )

            MiniPreview(pal)
            Spacer(Modifier.height(10.dp))

            // Which color you're editing
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                slots.forEach { sl ->
                    val on = sl.key == slot.key
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (on) ink.copy(alpha = 0.16f) else ink.copy(alpha = 0.06f))
                            .then(if (on) Modifier.border(1.5.dp, Color(Palettes.parse(sl.get(draft))), RoundedCornerShape(50)) else Modifier)
                            .clickable { slotKey = sl.key }
                            .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(20.dp).clip(CircleShape).background(Color(Palettes.parse(sl.get(draft)))).border(1.dp, ink.copy(alpha = 0.25f), CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text(sl.label, color = ink, fontSize = 12.5.sp, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            // Saturation / brightness square
            SvSquare(hsv[0], hsv[1], hsv[2]) { s, v -> setHsv(hsv[0], s, v) }
            Spacer(Modifier.height(12.dp))
            // Hue rainbow
            HueBar(hsv[0]) { h -> setHsv(h, hsv[1].coerceAtLeast(0.05f), hsv[2].coerceAtLeast(0.05f)) }
            Spacer(Modifier.height(12.dp))

            // Hex + harmonies
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color(Palettes.parse(slot.get(draft)))))
                Spacer(Modifier.width(10.dp))
                HexField(slot.get(draft), pal.accent) { setHex(it) }
                Spacer(Modifier.width(10.dp))
                Text("Try", color = ink.copy(alpha = 0.5f), fontSize = 11.sp)
                Spacer(Modifier.width(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    harmonies(hsv).forEach { c ->
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(Color(Palettes.parse(c)))
                                .border(1.dp, ink.copy(alpha = 0.25f), CircleShape)
                                .clickable { setHex(c) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            // Quick tools
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tool("Build the rest from Accent") {
                    val a = Palettes.parse(draft.accent)
                    val built = Palettes.fromColors(a, Palettes.parse(draft.accent2), null)
                    draft = built.copy(name = draft.name, accent = draft.accent, accent2 = draft.accent2)
                    hsv = hsvOf(slot.get(draft))
                }
                Tool("Surprise me") {
                    val h = Random.nextFloat() * 360f
                    val s = 0.45f + Random.nextFloat() * 0.4f
                    val a = android.graphics.Color.HSVToColor(floatArrayOf(h, s, 0.9f))
                    val b = android.graphics.Color.HSVToColor(floatArrayOf((h + listOf(30f, 150f, 180f, 210f).random()) % 360f, s * 0.9f, 0.85f))
                    draft = Palettes.fromColors(a, b, null).copy(name = draft.name)
                    hsv = hsvOf(slot.get(draft))
                }
                Tool("Lighter text") {
                    draft = draft.copy(foreground = "#f4f4f6", muted = "#a2a2ad")
                    hsv = hsvOf(slot.get(draft))
                }
                Tool("Deeper background") {
                    val bg = hsvOf(draft.background)
                    draft = draft.copy(background = hexOfHsv(bg[0], bg[1], (bg[2] * 0.6f).coerceAtMost(0.08f)))
                    hsv = hsvOf(slot.get(draft))
                }
                if (draft.gradient.size < 4) Tool("+ Gradient stop") {
                    draft = draft.copy(gradient = draft.gradient + draft.accent2)
                    slotKey = "grad${draft.gradient.size - 1}"
                }
                if (draft.gradient.size > 2) Tool("\u2212 Gradient stop") {
                    draft = draft.copy(gradient = draft.gradient.dropLast(1))
                    if (slotKey.startsWith("grad")) slotKey = "accent"
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Start from", color = ink.copy(alpha = 0.5f), fontSize = 11.sp, letterSpacing = 1.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (Palettes.presets + vm.state.value.settings.customPalettes).forEach { p ->
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                            draft = p.copy(name = draft.name)
                            hsv = hsvOf(slot.get(draft))
                        }.padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(Modifier.clip(RoundedCornerShape(8.dp))) {
                            listOf(p.background, p.accent, p.accent2, p.foreground).forEach { c ->
                                Box(Modifier.size(width = 12.dp, height = 26.dp).background(Color(Palettes.parse(c))))
                            }
                        }
                        Text(p.name, color = ink.copy(alpha = 0.7f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(56.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Tool(label: String, onClick: () -> Unit) {
    Text(
        label, color = Color.White, fontSize = 12.5.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** A few colors that go with the current one: complementary, split, triadic, lighter, darker. */
private fun harmonies(hsv: FloatArray): List<String> {
    val (h, s, v) = Triple(hsv[0], hsv[1], hsv[2])
    return listOf(
        hexOfHsv((h + 180f) % 360f, s, v),
        hexOfHsv((h + 30f) % 360f, s, v),
        hexOfHsv((h + 330f) % 360f, s, v),
        hexOfHsv((h + 120f) % 360f, s, v),
        hexOfHsv(h, (s * 0.6f), (v + 0.2f).coerceAtMost(1f)),
        hexOfHsv(h, (s + 0.15f).coerceAtMost(1f), v * 0.65f),
    )
}

@Composable
private fun HexField(hex: String, accent: Color, onHex: (String) -> Unit) {
    var text by remember(hex) { mutableStateOf(hex.removePrefix("#").uppercase()) }
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("#", color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp, fontFamily = FontFamily.Monospace)
        BasicTextField(
            value = text,
            onValueChange = { v ->
                val clean = v.filter { it.isLetterOrDigit() }.take(6).uppercase()
                text = clean
                if (clean.length == 6 && clean.all { it in "0123456789ABCDEF" }) onHex("#$clean")
            },
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
            modifier = Modifier.width(68.dp),
        )
    }
}

/** Saturation (left→right) and brightness (bottom→top) for the current hue. */
@Composable
private fun SvSquare(hue: Float, sat: Float, value: Float, onChange: (Float, Float) -> Unit) {
    var w by remember { mutableFloatStateOf(1f) }
    var h by remember { mutableFloatStateOf(1f) }
    val cb by androidx.compose.runtime.rememberUpdatedState(onChange)
    fun at(o: Offset) = cb((o.x / w).coerceIn(0f, 1f), 1f - (o.y / h).coerceIn(0f, 1f))
    val hueColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(150.dp)
            .clip(RoundedCornerShape(16.dp))
            .pointerInput(Unit) { detectTapGestures { at(it) } }
            .pointerInput(Unit) { detectDragGestures(onDragStart = { at(it) }) { c, _ -> at(c.position) } },
    ) {
        w = size.width
        h = size.height
        drawRect(Brush.horizontalGradient(listOf(Color.White, hueColor)))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val c = Offset(sat * size.width, (1f - value) * size.height)
        drawCircle(Color.Black.copy(alpha = 0.35f), 13.dp.toPx(), c)
        drawCircle(Color.White, 11.dp.toPx(), c, style = Stroke(3.dp.toPx()))
        drawCircle(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))), 8.dp.toPx(), c)
    }
}

@Composable
private fun HueBar(hue: Float, onChange: (Float) -> Unit) {
    var w by remember { mutableFloatStateOf(1f) }
    val cb by androidx.compose.runtime.rememberUpdatedState(onChange)
    fun at(x: Float) = cb((x / w).coerceIn(0f, 0.9999f) * 360f)
    val rainbow = remember { (0..12).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 30f % 360f, 1f, 1f))) } }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(26.dp)
            .pointerInput(Unit) { detectTapGestures { at(it.x) } }
            .pointerInput(Unit) { detectDragGestures(onDragStart = { at(it.x) }) { c, _ -> at(c.position.x) } },
    ) {
        w = size.width
        val bar = size.height * 0.6f
        drawRoundRect(Brush.horizontalGradient(rainbow), Offset(0f, (size.height - bar) / 2f), Size(size.width, bar), CornerRadius(bar / 2f, bar / 2f))
        val x = hue / 360f * size.width
        drawCircle(Color.Black.copy(alpha = 0.35f), size.height / 2f + 1.dp.toPx(), Offset(x, size.height / 2f))
        drawCircle(Color.White, size.height / 2f, Offset(x, size.height / 2f))
        drawCircle(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))), size.height / 2f - 4.dp.toPx(), Offset(x, size.height / 2f))
    }
}

/** A small strip of UI in the draft palette: a notification, a toggle, a slider and the gradient. */
@Composable
private fun MiniPreview(pal: Pal) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(pal.background)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(pal.surface).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(Brush.linearGradient(pal.gradient)))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Messages \u00b7 now", color = pal.muted, fontSize = 10.sp)
                Text("This is how text looks", color = pal.foreground, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(Modifier.size(width = 38.dp, height = 22.dp).clip(RoundedCornerShape(50)).background(pal.accent), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.padding(3.dp).size(16.dp).clip(CircleShape).background(Color.White))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(pal.foreground.copy(alpha = 0.15f))) {
                Box(Modifier.fillMaxWidth(0.62f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Brush.horizontalGradient(pal.gradient)))
            }
            Spacer(Modifier.width(10.dp))
            pal.ansi.drop(1).take(6).forEach { c ->
                Box(Modifier.padding(start = 3.dp).size(12.dp).clip(CircleShape).background(c))
            }
        }
    }
}

@Suppress("unused")
private fun Color.hex(): String = Palettes.hex(toArgb())
