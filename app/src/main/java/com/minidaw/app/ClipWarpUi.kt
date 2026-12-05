package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Те же правила отображения, что и в движке (warpSrcBeat): клип-доля -> доля исходника. */
fun warpMap(markers: List<Pair<Float, Float>>, start: Float, cb: Float): Float {
    var pa = 0f; var pb = start
    for (m in markers.sortedBy { it.first }) {
        if (cb < m.first) { val d = m.first - pa; return if (d > 1e-6f) pb + (m.second - pb) * (cb - pa) / d else m.second }
        pa = m.first; pb = m.second
    }
    return pb + (cb - pa)
}

@Composable
fun ClipWarpView(ui: UiState) {
    val t = ui.selectedTrack; val s = ui.selScene
    Column(Modifier.fillMaxSize().background(Pal.bg).verticalScroll(rememberScrollState()).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (t == null || s < 0 || s >= ui.sceneCount) { Text("Select a clip in SESSION", color = Pal.dim, fontSize = 12.sp); return@Column }
        val clip = t.clips[s]
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${t.name}  ›  ${if (clip.empty) "empty" else clip.name}", color = Pal.orange, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (clip.type == 1) Btn("SPLIT STEMS", false, Modifier.width(92.dp).height(26.dp), Pal.orange) { ui.splitStems(t, s) }
            if (!clip.empty) {
                Btn("Bounce", false, Modifier.width(56.dp).height(26.dp)) { ui.bounceToNewTrack(t, s) }
                Btn("Dup", false, Modifier.width(36.dp).height(26.dp)) { ui.duplicateClip(t, s) }
                if (clip.type == 2) Btn("×2 Loop", false, Modifier.width(56.dp).height(26.dp), Pal.orange) { ui.duplicateLoop(t, s) }
                Btn("Delete", false, Modifier.width(50.dp).height(26.dp), Pal.red) { ui.deleteClip(t, s) }
            } else Btn("Load audio…", false, Modifier.width(90.dp).height(26.dp)) { ui.requestLoad(t, s) }
        }
        if (clip.type == 1) WaveEditor(ui, t, s, clip)
        else if (clip.type == 2) Text("MIDI / Strudel clip — edit in SYNTH / CODE", color = Pal.dim, fontSize = 11.sp)
        if (!clip.empty) ClipParams(ui, t, s, clip)
        SceneParams(ui, s)
    }
}

/** Обратное отображение: доля исходника -> доля клипа (по тем же Warp-маркерам). */
fun warpInv(markers: List<Pair<Float, Float>>, start: Float, sb: Float): Float {
    var pa = 0f; var pb = start
    for (m in markers.sortedBy { it.first }) {
        if (sb < m.second) { val d = m.second - pb; return if (abs(d) > 1e-6f) pa + (sb - pb) * (m.first - pa) / d else m.first }
        pa = m.first; pb = m.second
    }
    return pa + (sb - pb)
}

private val GREY = Color(0xFF9A9A9A)

@Composable
private fun WaveEditor(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    val bins = 3000
    val wave = remember(t.id, s, clip.info[3], clip.src, clip.name) { FloatArray(bins * 2).also { Native.waveform(t.id, s, bins, it) } }
    val dens = LocalDensity.current
    var zoom by remember { mutableFloatStateOf(1f) }
    var sel by remember(t.id, s) { mutableIntStateOf(-1) }
    val len = max(0.25f, clip.lenBeats); val start = clip.info[4]; val srcBpm = max(20f, clip.info[2]); val frames = max(1, clip.frames)
    val srcFpb = 60f * 48000f / srcBpm
    val srcBeats = frames / srcFpb
    val loopOn = clip.info[17] > 0.5f
    // транзиенты исходника (кадры) -> доли исходника; пересчитываются при смене длины/старта
    val trBeats = remember(t.id, s, clip.info[3], clip.info[2], ui.tick / 30) { val buf = FloatArray(64); val n = Native.getTransients(t.id, s, buf); List(n) { buf[it] / srcFpb } }
    val hitPx = with(dens) { 28.dp.toPx() }; val rulerPx = with(dens) { 28.dp.toPx() }
    fun nudge(d: Float) {
        val i = sel; if (i !in clip.markers.indices) return
        val prev = clip.markers.getOrNull(i - 1)?.first ?: 0f; val next = clip.markers.getOrNull(i + 1)?.first ?: len
        val m = clip.markers[i]; clip.markers[i] = (m.first + d).coerceIn(prev + 0.0625f, next - 0.0625f) to m.second; ui.pushMarkers(t, s)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("WAVEFORM", color = Pal.dim, fontSize = 10.sp)
        Btn("−", false, Modifier.width(26.dp).height(22.dp)) { zoom = max(1f, zoom / 1.5f) }
        Btn("+", false, Modifier.width(26.dp).height(22.dp)) { zoom = min(16f, zoom * 1.5f) }
        Text(L("тап по серой метке: Warp-маркер • тап по флажку: выбрать • флажки S / E: начало и конец • двойной тап: маркер • долгий: удалить", "tap a grey mark: warp marker • tap a flag: select • S / E flags: start and end • double-tap: marker • long-press: delete"), color = Pal.dim, fontSize = 9.sp)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(178.dp).background(Pal.panel)) {
        val viewW = maxWidth
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            val w = viewW * zoom
            var drag by remember { mutableIntStateOf(-1) }           // >= 0 индекс маркера, -2 Start, -3 End
            var dragX by remember { mutableFloatStateOf(0f) }; var base by remember { mutableFloatStateOf(0f) }; var bpp by remember { mutableFloatStateOf(0f) }
            Canvas(Modifier.width(w).fillMaxHeight()
                .pointerInput(t.id, s, zoom, len, start) {
                    detectTapGestures(onTap = { o ->
                        val ms = clip.markers.toList(); val ppb = size.width / len
                        val mi = ms.indices.minByOrNull { abs(ms[it].first * ppb - o.x) }?.takeIf { abs(ms[it].first * ppb - o.x) < hitPx / 2 }
                        if (mi != null) { sel = mi; return@detectTapGestures }
                        val cand = trBeats.map { it to warpInv(ms, start, it) }.filter { it.second > 0.01f && it.second < len - 0.01f }
                        val tb = cand.minByOrNull { abs(it.second * ppb - o.x) }?.takeIf { abs(it.second * ppb - o.x) < hitPx / 2 }
                        if (tb != null && clip.markers.size < 16) { clip.markers.add(tb.second to tb.first); clip.markers.sortBy { it.first }; sel = clip.markers.indexOfFirst { it.first == tb.second }; ui.pushMarkers(t, s) }
                        else sel = -1
                    }, onDoubleTap = { o ->
                        var cb = o.x / size.width * len; cb = (cb * 16f).roundToInt() / 16f
                        if (clip.markers.size < 16 && cb > 0.01f && cb < len - 0.01f) { clip.markers.add(cb to warpMap(clip.markers, start, cb)); clip.markers.sortBy { it.first }; sel = clip.markers.indexOfFirst { it.first == cb }; ui.pushMarkers(t, s) }
                    }, onLongPress = { o ->
                        val cb = o.x / size.width * len; val i = clip.markers.indices.minByOrNull { abs(clip.markers[it].first - cb) }
                        if (i != null && abs(clip.markers[i].first - cb) < hitPx / (size.width / len)) { clip.markers.removeAt(i); sel = -1; ui.pushMarkers(t, s) }
                    })
                }
                .pointerInput(t.id, s, zoom, len, start) {
                    detectDragGestures(onDragStart = { o ->
                        val ppb = size.width / len; val ms = clip.markers.toList(); bpp = len / size.width; dragX = 0f
                        val mi = ms.indices.minByOrNull { abs(ms[it].first * ppb - o.x) }?.takeIf { abs(ms[it].first * ppb - o.x) < hitPx / 2 }
                        drag = when {
                            mi != null -> { sel = mi; mi }
                            o.y < rulerPx && o.x < hitPx -> { base = start; -2 }
                            o.y < rulerPx && o.x > size.width - hitPx -> { base = len; -3 }
                            else -> -1
                        }
                    }, onDragEnd = { if (drag >= 0) ui.pushMarkers(t, s); drag = -1 }, onDragCancel = { drag = -1 }) { ch, d ->
                        ch.consume(); dragX += d.x
                        when {
                            drag in clip.markers.indices -> {
                                val prev = clip.markers.getOrNull(drag - 1)?.first ?: 0f; val next = clip.markers.getOrNull(drag + 1)?.first ?: len
                                val cb = ((ch.position.x / size.width * len) * 16f).roundToInt() / 16f
                                clip.markers[drag] = cb.coerceIn(prev + 0.0625f, next - 0.0625f) to clip.markers[drag].second
                            }
                            drag == -2 -> { val v = ((base + dragX * bpp) * 4f).roundToInt() / 4f; ui.setClip(t, s, Native.C_START, v.coerceIn(0f, max(0f, srcBeats - 0.25f))) }
                            drag == -3 -> { val v = ((base + dragX * bpp) * 4f).roundToInt() / 4f; ui.setClip(t, s, Native.C_LEN, v.coerceIn(0.25f, max(0.25f, srcBeats - start))) }
                        }
                    }
                }) {
                ui.tick
                val W = size.width; val H = size.height; val top = rulerPx; val body = H - top; val mid = top + body / 2
                val ms = clip.markers.toList(); val ppb = W / len
                // линейка: скобка петли и флажки Start / End
                drawRect(Pal.panel2.copy(alpha = 0.55f), Offset(0f, 0f), androidx.compose.ui.geometry.Size(W, top))
                drawRect((if (loopOn) Pal.green else Pal.dim).copy(alpha = 0.35f), Offset(0f, top - 5f), androidx.compose.ui.geometry.Size(W, 5f))
                // сетка долей / тактов
                val ib = max(1, (len).toInt())
                for (b in 0..ib) { val x = b / len * W; drawLine(if (b % 4 == 0) Pal.orange.copy(alpha = 0.55f) else Pal.line.copy(alpha = 0.5f), Offset(x, top), Offset(x, H), 1f) }
                // форма волны, пересчитанная через Warp-маркеры
                var x = 0
                while (x < W.toInt()) {
                    val s0 = warpMap(ms, start, x / W * len) * srcFpb / frames; val s1 = warpMap(ms, start, (x + 1) / W * len) * srcFpb / frames
                    val b0 = (min(s0, s1) * bins).toInt().coerceIn(0, bins - 1); val b1 = (max(s0, s1) * bins).toInt().coerceIn(b0, bins - 1)
                    var mn = 1f; var mx = -1f; for (b in b0..min(b1, b0 + 8)) { mn = min(mn, wave[b * 2]); mx = max(mx, wave[b * 2 + 1]) }
                    if (mx >= mn) drawLine(Pal.orange, Offset(x.toFloat(), mid - mx * body / 2 * 0.95f), Offset(x.toFloat(), mid - mn * body / 2 * 0.95f - 1f), 1f)
                    x++
                }
                // серые метки транзиентов (тап превращает в Warp-маркер)
                for (tb in trBeats) {
                    val cb = warpInv(ms, start, tb); if (cb < 0.001f || cb > len - 0.001f) continue
                    if (ms.any { abs(it.first - cb) < 0.02f }) continue
                    val xx = cb * ppb; drawLine(GREY.copy(alpha = 0.55f), Offset(xx, top + 2f), Offset(xx, H), 1.5f)
                    val tri = androidx.compose.ui.graphics.Path().apply { moveTo(xx - 6f, top - 7f); lineTo(xx + 6f, top - 7f); lineTo(xx, top + 3f); close() }; drawPath(tri, GREY.copy(alpha = 0.7f))
                }
                // жёлтые флажки Warp-маркеров: крупные, над волной
                for ((i, m) in ms.withIndex()) {
                    val xx = m.first * ppb; val c = if (i == sel) Color.White else Pal.yellow
                    drawLine(Pal.yellow, Offset(xx, top - 2f), Offset(xx, H), if (i == sel) 3f else 2f)
                    drawRect(Pal.yellow, Offset(xx, 2f), androidx.compose.ui.geometry.Size(hitPx * 0.55f, top - 10f))
                    if (i == sel) drawRect(c, Offset(xx, 2f), androidx.compose.ui.geometry.Size(hitPx * 0.55f, top - 10f), style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
                }
                // флажки Start (слева) и End (справа)
                drawRect(Pal.green, Offset(0f, 2f), androidx.compose.ui.geometry.Size(hitPx * 0.7f, top - 10f)); drawLine(Pal.green, Offset(0f, 2f), Offset(0f, H), 3f)
                drawRect(Pal.red, Offset(W - hitPx * 0.7f, 2f), androidx.compose.ui.geometry.Size(hitPx * 0.7f, top - 10f)); drawLine(Pal.red, Offset(W - 1.5f, 2f), Offset(W - 1.5f, H), 3f)
                val pr = if (t.playing == s) ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4] else -1f
                if (pr >= 0f) drawLine(Pal.red, Offset(pr * W, top), Offset(pr * W, H), 2f)
            }
        }
    }
    // панель точной подстройки выбранного маркера и операции с клипом
    val hasSel = sel in clip.markers.indices
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (hasSel) L("Маркер ${sel + 1}", "Marker ${sel + 1}") else L("маркер не выбран", "no marker selected"), color = if (hasSel) Pal.yellow else Pal.dim, fontSize = 10.sp, modifier = Modifier.width(78.dp))
        Btn("−1/16", false, Modifier.weight(1f).height(26.dp)) { nudge(-0.0625f) }
        Btn("+1/16", false, Modifier.weight(1f).height(26.dp)) { nudge(0.0625f) }
        Btn("Snap to Transient", false, Modifier.weight(2.2f).height(26.dp), Pal.yellow) {
            val i = sel; if (i in clip.markers.indices && trBeats.isNotEmpty()) { val m = clip.markers[i]; val tb = trBeats.minByOrNull { abs(it - m.second) }!!; clip.markers[i] = m.first to tb; ui.pushMarkers(t, s) }
        }
        Btn("Delete Marker", false, Modifier.weight(2f).height(26.dp), Pal.red) { val i = sel; if (i in clip.markers.indices) { clip.markers.removeAt(i); sel = -1; ui.pushMarkers(t, s) } }
        Btn("Reset Warping", false, Modifier.weight(2f).height(26.dp), Pal.red) { clip.markers.clear(); sel = -1; ui.pushMarkers(t, s) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Btn("Loop", loopOn, Modifier.weight(1f).height(26.dp), Pal.green) { ui.setClip(t, s, Native.C_LOOP, if (loopOn) 0f else 1f) }
        Btn("Crop", false, Modifier.weight(1f).height(26.dp), Pal.orange) { ui.cropClip(t, s) }
        Btn("Duplicate Loop", false, Modifier.weight(2f).height(26.dp), Pal.orange) { ui.duplicateLoop(t, s) }
        Btn("Re-detect", false, Modifier.weight(1.4f).height(26.dp)) { Native.detectTransients(t.id, s, 0.5f); ui.message = L("Транзиенты пересчитаны", "Transients re-detected") }
    }
    Text("${clip.markers.size} warp marker(s) • ${trBeats.size} transient(s) • applied in Beats / Tones / Texture / Complex / Re-Pitch modes", color = Pal.dim, fontSize = 9.sp)
}

@Composable
private fun ClipParams(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ClipParamsRow(ui, t, s, clip)
        if (clip.type == 1) SamplerSection(ui, t, s, clip)
        if (clip.type == 1) AudioToMidiSection(ui, t, s)
    }
}

/** Режим сэмплера аудиоклипа (по механике Simpler): Classic / One-Shot / Slice и нарезка по транзиентам, сетке или регионам. */
@Composable
private fun SamplerSection(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    var playMode by remember { mutableIntStateOf(2) }
    var sliceBy by remember { mutableIntStateOf(0) }
    var sens by remember { mutableFloatStateOf(0.5f) }
    var regions by remember { mutableIntStateOf(8) }
    val sliceNames = listOf("Slice by: Transients", "Slice by: 1/4 beat", "Slice by: 1/8 beat", "Slice by: 1/16 beat", "Slice by: Regions")
    Column(Modifier.fillMaxWidth().background(Pal.panel).padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("SAMPLER MODE", color = Pal.blue, fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chooser(listOf("Classic (keys, loop)", "One-Shot", "Slice (keys from C1)"), playMode, { playMode = it }, Modifier.weight(1f))
            if (playMode == 2) Chooser(sliceNames, sliceBy, { sliceBy = it }, Modifier.weight(1f))
        }
        if (playMode == 2 && sliceBy == 0) ParamRow("Sensitivity", sens, "${(sens * 100).toInt()}%", { sens = it }, Pal.blue)
        if (playMode == 2 && sliceBy == 4) ParamRow("Regions", (regions - 2) / 62f, "$regions", { regions = 2 + (it * 62f).roundToInt() }, Pal.blue)
        Btn("\u2192 Sampler track", false, Modifier.fillMaxWidth().height(26.dp), Pal.blue) { ui.clipToSampler(t, s, playMode, sliceBy, regions, sens) }
        Text("Creates a MIDI track with a Sampler that holds this clip. Slice mode also writes a MIDI clip with one note per slice (C1 and up), so the loop plays like the original and the slices can be rearranged.", fontSize = 9.sp, color = Pal.dim)
    }
}

@Composable
private fun ClipParamsRow(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    val i = clip.info
    fun g(p: Int) = i[CLIP_IDX[p] ?: 0]
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (clip.type == 1) {
                Text("WARP", color = Pal.orange, fontSize = 10.sp)
                Chooser(Names.warp.mapIndexed { k, n -> if (k == 2) "Beats (WSOLA)" else if (k == 3) "Tones (WSOLA)" else n }, g(Native.C_WARP).toInt(), { ui.setClip(t, s, Native.C_WARP, it.toFloat()); if (it == 2) Native.detectTransients(t.id, s, 0.5f) })
                ParamRow("Source BPM", ((g(Native.C_BPM) - 40f) / 200f).coerceIn(0f, 1f), String.format("%.1f", g(Native.C_BPM)), { ui.setClip(t, s, Native.C_BPM, 40f + it * 200f) }, Pal.orange)
                ParamRow("Start", (g(Native.C_START) / 16f).coerceIn(0f, 1f), String.format("%.2f", g(Native.C_START)), { ui.setClip(t, s, Native.C_START, (it * 16f * 4).roundToInt() / 4f) })
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Btn("Reverse", g(Native.C_REVERSE) > 0.5f, Modifier.weight(1f).height(22.dp)) { ui.setClip(t, s, Native.C_REVERSE, if (g(Native.C_REVERSE) > 0.5f) 0f else 1f) }
                    for (b in intArrayOf(1, 2, 4, 8, 16)) Btn("$b", abs(g(Native.C_LEN) - b * 4f) < 0.01f, Modifier.width(26.dp).height(22.dp)) { ui.setClip(t, s, Native.C_LEN, b * 4f) }
                }
            } else {
                Text("LENGTH", color = Pal.orange, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { for (b in intArrayOf(1, 2, 4, 8, 16)) Btn("$b bar", abs(g(Native.C_LEN) - b * 4f) < 0.01f, Modifier.width(44.dp).height(22.dp)) { ui.setClip(t, s, Native.C_LEN, b * 4f) } }
            }
            ParamRow("Transpose", (g(Native.C_TRANSPOSE) + 12f) / 24f, String.format("%+.0f st", g(Native.C_TRANSPOSE)), { ui.setClip(t, s, Native.C_TRANSPOSE, (it * 24f - 12f).roundToInt().toFloat()) }, Pal.orange, 0.5f, true)
            if (clip.type == 1) ParamRow("Detune", (g(Native.C_DETUNE) + 50f) / 100f, String.format("%+.0f ct", g(Native.C_DETUNE)), { ui.setClip(t, s, Native.C_DETUNE, (it * 100f - 50f).roundToInt().toFloat()) }, Pal.orange, 0.5f, true)
            if (clip.type == 1) {
                Chooser(Names.clipEnv, g(Native.C_ENV).toInt(), { ui.setClip(t, s, Native.C_ENV, it.toFloat()) })
                if (g(Native.C_ENV) > 0.5f) ParamRow("Env depth", g(Native.C_ENVD), "${(g(Native.C_ENVD) * 100).toInt()}%", { ui.setClip(t, s, Native.C_ENVD, it) }, Pal.orange)
            }
            ParamRow("Gain", ((g(Native.C_GAIN) + 24f) / 36f).coerceIn(0f, 1f), String.format("%+.1f dB", g(Native.C_GAIN)), { ui.setClip(t, s, Native.C_GAIN, it * 36f - 24f) }, Pal.orange, 24f / 36f)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("LAUNCH  •  NEXT ACTIONS", color = Pal.green, fontSize = 10.sp)
            Chooser(Names.launchMode, g(Native.C_LMODE).toInt(), { ui.setClip(t, s, Native.C_LMODE, it.toFloat()) })
            Chooser(Names.legato, g(Native.C_LEGATO).toInt(), { ui.setClip(t, s, Native.C_LEGATO, it.toFloat()) })
            Chooser(listOf("Global quant") + Names.quant, if (g(Native.C_LQ) >= 255f) 0 else g(Native.C_LQ).toInt() + 1, { ui.setClip(t, s, Native.C_LQ, if (it == 0) 255f else (it - 1).toFloat()) })
            Chooser(Names.release.map { "Release: $it" }, g(Native.C_RELEASE).toInt(), { ui.setClip(t, s, Native.C_RELEASE, it.toFloat()) })
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Chooser(Names.actions.map { "A: $it" }, g(Native.C_ACTA).toInt(), { ui.setClip(t, s, Native.C_ACTA, it.toFloat()) }, Modifier.weight(1f), Pal.panel2)
                Chooser(Names.actions.map { "B: $it" }, g(Native.C_ACTB).toInt(), { ui.setClip(t, s, Native.C_ACTB, it.toFloat()) }, Modifier.weight(1f), Pal.panel2)
            }
            ParamRow("Chance A", g(Native.C_CHANCE) / 100f, "${g(Native.C_CHANCE).toInt()}%", { ui.setClip(t, s, Native.C_CHANCE, (it * 100f).roundToInt().toFloat()) }, Pal.green)
            ParamRow("Repeats", (g(Native.C_REPEATS) - 1f) / 15f, "${g(Native.C_REPEATS).toInt()}x", { ui.setClip(t, s, Native.C_REPEATS, 1f + (it * 15f).roundToInt()) }, Pal.green)
        }
    }
}

@Composable
private fun SceneParams(ui: UiState, s: Int) {
    if (s >= 32) return
    val v = ui.project[20 + s]
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("SCENE ${s + 1} tempo", color = Pal.dim, fontSize = 10.sp, modifier = Modifier.width(100.dp))
        Btn("Off", v <= 20f, Modifier.width(36.dp).height(22.dp)) { ui.setSceneBpm(s, 0f) }
        HSlider(((if (v > 20f) v else ui.bpm) - 60f) / 140f, { ui.setSceneBpm(s, 60f + it * 140f) }, Modifier.weight(1f).height(14.dp), Pal.yellow)
        Text(if (v > 20f) String.format("%.1f", v) else "—", color = Pal.text, fontSize = 10.sp, modifier = Modifier.width(44.dp))
    }
}

/** Audio -> MIDI: напетую мелодию или битбокс превращает в MIDI-клип на новой дорожке. */
@Composable
private fun AudioToMidiSection(ui: UiState, t: TrackUi, s: Int) {
    var mode by remember { mutableIntStateOf(0) }
    var sens by remember { mutableFloatStateOf(0.5f) }
    var gridIdx by remember { mutableIntStateOf(3) }
    var snap by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth().background(Pal.panel).padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("AUDIO \u2192 MIDI", color = Pal.green, fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chooser(listOf("Melody (pitch)", "Drums (Kick/Snare/Hat)"), mode, { mode = it }, Modifier.weight(1f))
            Chooser(listOf("Off", "1/64", "1/32", "1/16", "1/8", "1/4"), gridIdx, { gridIdx = it }, Modifier.weight(1f))
        }
        ParamRow("Sensitivity", sens, "${(sens * 100).toInt()}%", { sens = it }, Pal.green)
        if (mode == 0) Btn("Snap to project key", snap, Modifier.fillMaxWidth().height(24.dp), Pal.green) { snap = !snap }
        Btn("\u2192 MIDI track", false, Modifier.fillMaxWidth().height(26.dp), Pal.green) { ui.audioToMidi(t, s, mode == 1, sens, gridIdx, snap) }
        Text(L("Мелодия: определяет высоту тона и длительность нот (одна нота за раз), притягивает к тональности проекта. Ударные: Kick 36, Snare 38, Hi-Hat 42 по атакам и спектру.", "Melody: detects pitch and note length (one note at a time) and can snap to the project key. Drums: Kick 36, Snare 38, Hi-Hat 42 from attacks and spectrum."), fontSize = 9.sp, color = Pal.dim)
    }
}
