package com.aicodeplace.earthview.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aicodeplace.earthview.EarthViewModel
import com.aicodeplace.earthview.core.Layers
import com.aicodeplace.earthview.core.MapLayer
import com.aicodeplace.earthview.core.TimeMode
import com.aicodeplace.earthview.core.Times
import com.aicodeplace.earthview.core.fmtCoords
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.TilesOverlay
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * osmdroid tile source for one of our layers. [key] names the disk cache, so a new date or a
 * refreshed live layer never shows stale tiles.
 */
private class LayerSource(val layer: MapLayer, val date: LocalDate?, key: String) :
    OnlineTileSourceBase(key, 0, layer.maxZoom, 256, "." + layer.ext, arrayOf(""), layer.credit) {
    override fun getTileURLString(index: Long): String =
        layer.url(MapTileIndex.getZoom(index), MapTileIndex.getX(index), MapTileIndex.getY(index), date)
}

private fun sourceFor(layer: MapLayer, date: LocalDate, liveStamp: Long): LayerSource {
    val key = when (layer.time) {
        TimeMode.NONE -> layer.id
        TimeMode.DAILY -> "${layer.id}-$date"
        // Live layers get a new cache name every 10 minutes (or when you tap refresh).
        TimeMode.LIVE -> "${layer.id}-${Times.floor(Instant.ofEpochMilli(liveStamp), 10).epochSecond}"
    }
    return LayerSource(layer, date, key)
}

private fun alphaFilter(a: Float) = ColorMatrixColorFilter(ColorMatrix().apply { setScale(1f, 1f, 1f, a) })

@Composable
fun MapScreen(vm: EarthViewModel) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var baseId by remember { mutableStateOf(vm.settings.baseLayer) }
    var overlayId by remember { mutableStateOf(vm.settings.overlay) }
    var opacity by remember { mutableFloatStateOf(vm.settings.overlayOpacity) }
    var date by remember { mutableStateOf(Times.yesterdayUtc()) }
    var liveStamp by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tapped by remember { mutableStateOf<GeoPoint?>(null) }
    var showLayers by remember { mutableStateOf(true) }

    val base = Layers.byId(baseId) ?: Layers.s2cloudless
    val overlay = Layers.byId(overlayId)

    val map = remember {
        MapView(ctx).apply {
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            isHorizontalMapRepetitionEnabled = true
            isVerticalMapRepetitionEnabled = false
            minZoomLevel = 2.0
            val start = vm.place
            controller.setZoom(if (start != null) 8.0 else 3.0)
            controller.setCenter(if (start != null) GeoPoint(start.lat, start.lon) else GeoPoint(38.0, 20.0))
        }
    }
    val marker = remember { Marker(map).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM) } }
    var overlayView by remember { mutableStateOf<TilesOverlay?>(null) }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean { tapped = p; return true }
            override fun longPressHelper(p: GeoPoint): Boolean { tapped = p; return true }
        }))
        onDispose { lifecycle.removeObserver(obs); map.onDetach() }
    }

    // Base layer
    LaunchedEffect(baseId, date, liveStamp) {
        map.setTileSource(sourceFor(base, date, liveStamp))
        vm.settings.baseLayer = baseId
    }
    // Overlay
    LaunchedEffect(overlayId, date, liveStamp) {
        overlayView?.let { map.overlays.remove(it); it.onDetach(map) }
        overlayView = overlay?.let { l ->
            TilesOverlay(MapTileProviderBasic(ctx, sourceFor(l, date, liveStamp)), ctx).apply {
                loadingBackgroundColor = android.graphics.Color.TRANSPARENT
                loadingLineColor = android.graphics.Color.TRANSPARENT
                setColorFilter(alphaFilter(opacity))
            }
        }
        overlayView?.let { map.overlays.add(1.coerceAtMost(map.overlays.size), it) }
        vm.settings.overlay = overlayId
        // Coarse live layers stop at a low zoom; don't let the map zoom past what they have.
        map.maxZoomLevel = minOf(base.maxZoom, overlay?.maxZoom ?: 99).toDouble().coerceAtLeast(6.0)
        map.invalidate()
    }
    LaunchedEffect(opacity) {
        overlayView?.setColorFilter(alphaFilter(opacity))
        vm.settings.overlayOpacity = opacity
        map.invalidate()
    }
    LaunchedEffect(tapped) {
        val t = tapped
        map.overlays.remove(marker)
        if (t != null) { marker.position = t; map.overlays.add(marker) }
        map.invalidate()
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ map }, Modifier.fillMaxSize())

        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 4.dp)) {
            if (showLayers) {
                ChipRow("Picture", Layers.bases, baseId) { baseId = it }
                ChipRow("Weather on top", Layers.overlays, overlayId, allowNone = true) { overlayId = it }
                if (base.time == TimeMode.DAILY || overlay?.time == TimeMode.DAILY) DateBar(date) { date = it }
                if (overlay != null) {
                    Row(Modifier.padding(horizontal = 12.dp).background(Color(0xAA0A0D10), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Opacity", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        Slider(opacity, { opacity = it }, Modifier.width(180.dp).padding(start = 8.dp), valueRange = 0.2f..1f)
                    }
                }
            }
            TextButton(onClick = { showLayers = !showLayers }, Modifier.padding(start = 8.dp)) {
                Text(if (showLayers) "Hide layers" else "Layers", color = Color.White,
                    modifier = Modifier.background(Color(0xAA0A0D10), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }

        Column(Modifier.align(Alignment.CenterEnd).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (base.time == TimeMode.LIVE || overlay?.time == TimeMode.LIVE) {
                SmallFloatingActionButton(onClick = { liveStamp = System.currentTimeMillis() }) { Icon(Icons.Default.Refresh, "Refresh live images") }
            }
            vm.place?.let { p ->
                SmallFloatingActionButton(onClick = { map.controller.animateTo(GeoPoint(p.lat, p.lon), 10.0, 800L) }) {
                    Icon(Icons.Default.LocationOn, "Go to ${p.name}")
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            tapped?.let { t ->
                Card(
                    Modifier.fillMaxWidth().padding(10.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Selected point", style = MaterialTheme.typography.titleMedium)
                            Text(fmtCoords(t.latitude, t.longitude), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { tapped = null }) { Text("Close") }
                        Button(onClick = { vm.chooseHere(t.latitude, t.longitude) }) { Text("Weather & photos") }
                    }
                }
            }
            Text(
                listOfNotNull(base.credit, overlay?.credit).distinct().joinToString(" · "),
                Modifier.fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 2.dp),
                color = Color(0xFFDDDDDD), style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun ChipRow(label: String, layers: List<MapLayer>, selected: String, allowNone: Boolean = false, onPick: (String) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Text(label, Modifier.background(Color(0xAA0A0D10), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 6.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
        if (allowNone) item {
            FilterChip(selected = selected.isEmpty(), onClick = { onPick("") }, label = { Text("None") }, colors = chipColors())
        }
        items(layers, key = { it.id }) { l ->
            FilterChip(selected = selected == l.id, onClick = { onPick(if (allowNone && selected == l.id) "" else l.id) },
                label = { Text(l.title) }, colors = chipColors())
        }
    }
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    containerColor = Color(0xCC12171B), labelColor = Color.White,
    selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
)

private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy")

@Composable
private fun DateBar(date: LocalDate, onDate: (LocalDate) -> Unit) {
    val newest = Times.yesterdayUtc().plusDays(1)
    Row(Modifier.padding(horizontal = 12.dp).background(Color(0xAA0A0D10), RoundedCornerShape(12.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onDate(date.minusDays(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Day before", tint = Color.White) }
        Text(date.format(dateFmt), color = Color.White, style = MaterialTheme.typography.labelLarge)
        IconButton(onClick = { onDate(date.plusDays(1)) }, enabled = date < newest) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Day after", tint = if (date < newest) Color.White else Color.Gray)
        }
    }
}

