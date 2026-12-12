package com.aicodeplace.threatmap.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.threatmap.ConnState
import com.aicodeplace.threatmap.ThreatViewModel
import com.aicodeplace.threatmap.core.Arc
import com.aicodeplace.threatmap.core.ArcTiming
import com.aicodeplace.threatmap.core.AttackEvent
import com.aicodeplace.threatmap.core.Country
import com.aicodeplace.threatmap.core.MapProjection
import com.aicodeplace.threatmap.core.flagEmoji

/** Country shapes as Paths for one canvas size; rebuilt only when the size changes. */
private class WorldPaths {
    var size: Size = Size.Zero
    var proj: MapProjection? = null
    var land = Path()
    var grid = Path()

    fun update(size: Size, world: List<Country>, count: Int) {
        if (size == this.size && count == builtFor) return
        this.size = size
        builtFor = count
        val p = MapProjection(size.width, size.height)
        proj = p
        land = Path().apply {
            for (c in world) for (ring in c.rings) {
                var i = 0
                while (i < ring.size) {
                    val x = p.x(ring[i].toDouble())
                    val y = p.y(ring[i + 1].toDouble())
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                    i += 2
                }
                close()
            }
        }
        grid = Path().apply {
            for (lon in -180..180 step 30) { moveTo(p.x(lon.toDouble()), p.y(80.0)); lineTo(p.x(lon.toDouble()), p.y(-60.0)) }
            for (lat in -60..80 step 20) { moveTo(p.x(-180.0), p.y(lat.toDouble())); lineTo(p.x(180.0), p.y(lat.toDouble())) }
        }
    }

    private var builtFor = -1
}

@Composable
fun MapScreen(vm: ThreatViewModel, onEvent: (AttackEvent) -> Unit) {
    val settings = vm.settings
    val timing = remember(settings.flightSeconds) {
        ArcTiming(flightMs = settings.flightSeconds * 1000f, impactMs = 1200f)
    }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(timing) {
        while (true) withFrameNanos { f ->
            frame = f
            vm.pruneArcs(monotonicNanos(), timing.totalMs)
        }
    }
    val view = LocalView.current
    DisposableEffect(settings.keepScreenOn) {
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val paths = remember { WorldPaths() }
    val world = vm.world
    val pt = remember { FloatArray(2) }

    Box(Modifier.fillMaxSize().background(Palette.Background)) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, dPan, dZoom, _ ->
                        val newZoom = (zoom * dZoom).coerceIn(1f, 10f)
                        val raw = (pan - centroid) * (newZoom / zoom) + centroid + dPan
                        zoom = newZoom
                        // keep the map on screen
                        pan = Offset(
                            raw.x.coerceIn(size.width * (1 - zoom), 0f),
                            raw.y.coerceIn(size.height * (1 - zoom), 0f),
                        )
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { zoom = 1f; pan = Offset.Zero })
                },
        ) {
            paths.update(size, world, world.size)
            val proj = paths.proj ?: return@Canvas
            @Suppress("UNUSED_VARIABLE") val f = frame // redraw on every frame
            val now = monotonicNanos()
            withTransform({
                translate(pan.x, pan.y)
                scale(zoom, zoom, pivot = Offset.Zero)
            }) {
                val px = 1f / zoom
                drawPath(paths.grid, Palette.Grid, style = Stroke(width = px))
                drawPath(paths.land, Palette.Land)
                drawPath(paths.land, Palette.Border, style = Stroke(width = 0.8f * px))
                for (arc in vm.arcs) drawArc(arc.event, arc.srcLat, arc.srcLon, (now - arc.startNanos) / 1e6f, timing, proj, px, pt)
            }
        }

        Overlay(vm)
        Ticker(vm, onEvent, Modifier.align(Alignment.BottomCenter))
    }
}

/** The clock arcs are stamped with (ThreatViewModel.addEvents); on Android it equals System.nanoTime(). */
private fun monotonicNanos(): Long = android.os.SystemClock.uptimeMillis() * 1_000_000L

private fun DrawScope.drawArc(
    e: AttackEvent, srcLat: Double, srcLon: Double, ageMs: Float, timing: ArcTiming, p: MapProjection, px: Float, pt: FloatArray,
) {
    val (head, tail, alpha) = timing.at(ageMs) ?: return
    val x0 = p.x(srcLon); val y0 = p.y(srcLat)
    val x1 = p.x(e.dst.lon); val y1 = p.y(e.dst.lat)
    val (cx, cy) = Arc.controlPoint(x0, y0, x1, y1)
    val color = Palette.category(e.category)
    val path = Path()
    val steps = 20
    for (k in 0..steps) {
        Arc.point(x0, y0, cx, cy, x1, y1, tail + (head - tail) * k / steps, pt)
        if (k == 0) path.moveTo(pt[0], pt[1]) else path.lineTo(pt[0], pt[1])
    }
    // soft glow, then the bright core
    drawPath(path, color.copy(alpha = 0.25f * alpha), style = Stroke(width = 5f * px, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
    drawPath(path, color.copy(alpha = 0.9f * alpha), style = Stroke(width = 1.6f * px, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
    Arc.point(x0, y0, cx, cy, x1, y1, head, pt)
    drawCircle(color.copy(alpha = alpha), radius = 2.6f * px, center = Offset(pt[0], pt[1]))
    if (e.fresh) drawCircle(Palette.Fresh.copy(alpha = alpha), radius = 5f * px, center = Offset(pt[0], pt[1]), style = Stroke(1.2f * px))
    // launch pulse at the source
    val launch = (ageMs / 1200f).coerceIn(0f, 1f)
    if (launch < 1f) drawCircle(color.copy(alpha = 0.5f * (1 - launch)), radius = (3f + launch * 14f) * px, center = Offset(x0, y0))
    // impact ring at the target
    if (ageMs > timing.flightMs) {
        val k = (ageMs - timing.flightMs) / timing.impactMs
        drawCircle(color.copy(alpha = 0.7f * (1 - k)), radius = (2f + k * 16f) * px, center = Offset(x1, y1), style = Stroke(1.4f * px))
    }
}

@Composable
private fun Overlay(vm: ThreatViewModel) {
    @Suppress("UNUSED_VARIABLE") val t = vm.tick // recompose when events arrive
    val now = System.currentTimeMillis()
    val stats = vm.stats
    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(vm.conn)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("${vm.counter.perWindow(now)}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("events / min", fontSize = 10.sp, color = Palette.Dim)
                    }
                }
            }
            if (stats != null) {
                Panel {
                    Text(compact(stats.indicators), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("bad IPs in feeds", fontSize = 10.sp, color = Palette.Dim)
                }
                Panel {
                    Text("${stats.feedsOk}/${stats.feedsEnabled}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("feeds online", fontSize = 10.sp, color = Palette.Dim)
                }
            }
        }
        if (vm.conn != ConnState.Connected) {
            Panel {
                Text(
                    when (vm.conn) {
                        ConnState.NotConfigured -> "Set your server address in Settings."
                        ConnState.Connecting -> "Connecting…"
                        ConnState.AuthFailed -> vm.connError
                        else -> "Reconnecting… ${vm.connError}".trim()
                    },
                    fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // category legend: tap to hide or show
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in vm.categories) {
                val hidden = c.id in vm.settings.hiddenCategories
                Row(
                    Modifier
                        .alpha(if (hidden) 0.35f else 1f)
                        .background(Palette.Panel, RoundedCornerShape(50))
                        .border(1.dp, Palette.Line, RoundedCornerShape(50))
                        .clickable { vm.toggleCategory(c.id) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).background(Palette.category(c.id), CircleShape))
                    Spacer(Modifier.width(5.dp))
                    Text(c.label, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun Ticker(vm: ThreatViewModel, onEvent: (AttackEvent) -> Unit, modifier: Modifier) {
    @Suppress("UNUSED_VARIABLE") val t = vm.tick
    val filter = vm.settings.filter
    val latest = vm.events.asSequence().filter { filter.accepts(it) }.take(3).toList()
    if (latest.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(10.dp)) {
        Panel(Modifier.fillMaxWidth()) {
            for (e in latest) {
                Row(
                    Modifier.fillMaxWidth().clickable { onEvent(e) }.padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).background(Palette.category(e.category), CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${flagEmoji(e.src.cc)} ${e.ip}${e.port?.let { ":$it" } ?: ""} → ${e.dst.city}",
                        fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    if (e.fresh) FreshBadge()
                    Text(" ${categoryLabel(vm, e.category)}", fontSize = 11.sp, color = Palette.Dim, maxLines = 1)
                }
            }
            Text("Arcs end at estimated targets: public feeds list attackers, not victims.", fontSize = 9.sp, color = Palette.Dim)
        }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .background(Palette.Panel, RoundedCornerShape(10.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) { content() }
}

@Composable
fun StatusDot(state: ConnState) {
    val c = when (state) {
        ConnState.Connected -> Palette.Ok
        ConnState.Connecting -> Palette.Warn
        else -> Palette.Bad
    }
    Box(Modifier.size(9.dp).background(c, CircleShape))
}

@Composable
fun FreshBadge() {
    Text(
        "NEW", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Palette.Background,
        modifier = Modifier.padding(start = 4.dp).background(Palette.Fresh, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
    )
}

fun categoryLabel(vm: ThreatViewModel, id: String): String = vm.categories.firstOrNull { it.id == id }?.label ?: id

fun compact(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 10_000 -> "${n / 1000}k"
    else -> "%,d".format(n)
}
