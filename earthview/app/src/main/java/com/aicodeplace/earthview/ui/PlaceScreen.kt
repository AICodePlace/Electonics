package com.aicodeplace.earthview.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.aicodeplace.earthview.EarthViewModel
import com.aicodeplace.earthview.Load
import com.aicodeplace.earthview.Tab
import com.aicodeplace.earthview.core.Forecast
import com.aicodeplace.earthview.core.Geo
import com.aicodeplace.earthview.core.GeoSat
import com.aicodeplace.earthview.core.Place
import com.aicodeplace.earthview.core.Snapshots
import com.aicodeplace.earthview.core.Times
import com.aicodeplace.earthview.core.WeatherCode
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val hm = DateTimeFormatter.ofPattern("HH:mm")
private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM")

@Composable
fun PlaceScreen(vm: EarthViewModel, open: (Viewable) -> Unit) {
    val place = vm.place
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { FindPlace(vm) }
        if (place == null) {
            item {
                Text(
                    "Pick a place: search for a town, use your location, or tap a point on the Map. " +
                        "You'll see its weather forecast, a live weather-satellite picture, today's photo from orbit " +
                        "and a 10 m Sentinel-2 picture.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@LazyColumn
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(place.name, style = MaterialTheme.typography.headlineSmall)
                    Text(place.coords, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { vm.tab = Tab.MAP }) { Text("On map") }
            }
        }
        item { WeatherCard(vm) }
        item(key = "sat-${place.lat}-${place.lon}") { WeatherSatCard(place, open) }
        item(key = "daily-${place.lat}-${place.lon}") { DailyPhotoCard(place, open) }
        item(key = "s2-${place.lat}-${place.lon}") { CloudlessCard(place, open) }
        item { CopernicusCard(vm, open) }
    }
}

// ---------- Choosing a place ----------

@Composable
private fun FindPlace(vm: EarthViewModel) {
    val ctx = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    var q by remember { mutableStateOf("") }
    var locating by remember { mutableStateOf<String?>(null) }

    fun locate() {
        locating = "Finding your location…"
        currentLocation(ctx) { loc ->
            locating = if (loc == null) "Location is off or not available. Turn on location and try again." else null
            if (loc != null) vm.chooseHere(loc.latitude, loc.longitude)
        }
    }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) locate() else locating = "Location permission was not given."
    }

    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Search a town or place") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = ""; vm.clearSearch() }) { Icon(Icons.Default.Clear, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search(q); keyboard?.hide() }),
                shape = RoundedCornerShape(14.dp),
            )
            IconButton(onClick = {
                val has = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    .any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
                if (has) locate() else askPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { Icon(Icons.Default.LocationOn, "My location", tint = MaterialTheme.colorScheme.primary) }
        }
        locating?.let { Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall) }

        when (val r = vm.searchResults) {
            Load.Idle -> {}
            Load.Loading -> Busy()
            is Load.Failed -> ErrorText(r.message)
            is Load.Done -> Column(Modifier.padding(top = 6.dp)) {
                if (r.value.isEmpty()) Text("Nothing found.", Modifier.padding(8.dp))
                r.value.forEach { g ->
                    Text(
                        g.label,
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                            vm.choose(Place(g.name + if (g.country.isNotBlank()) ", ${g.country}" else "", g.lat, g.lon))
                            vm.clearSearch(); q = ""; keyboard?.hide()
                        }.padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                    HorizontalDivider()
                }
            }
        }
        if (vm.recent.isNotEmpty() && vm.searchResults == Load.Idle) {
            LazyRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(vm.recent, key = { "${it.lat},${it.lon}" }) { p ->
                    InputChip(
                        selected = vm.place?.let { it.lat == p.lat && it.lon == p.lon } == true,
                        onClick = { vm.choose(p) },
                        label = { Text(p.name.substringBefore(',')) },
                        trailingIcon = { Icon(Icons.Default.Clear, "Forget", Modifier.size(16.dp).clickable { vm.forget(p) }) },
                    )
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
private fun currentLocation(ctx: Context, done: (Location?) -> Unit) {
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
    if (provider == null) { done(null); return }
    val last = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
    runCatching {
        LocationManagerCompat.getCurrentLocation(lm, provider, CancellationSignal(), ContextCompat.getMainExecutor(ctx)) { loc ->
            done(loc ?: last)
        }
    }.onFailure { done(last) }
}

// ---------- Weather forecast ----------

@Composable
private fun WeatherCard(vm: EarthViewModel) {
    Section("Weather", "Open-Meteo forecast") {
        when (val f = vm.forecast) {
            Load.Idle, Load.Loading -> Busy()
            is Load.Failed -> { ErrorText(f.message); TextButton(onClick = { vm.loadForecast() }) { Text("Try again") } }
            is Load.Done -> Forecast(f.value)
        }
    }
}

@Composable
private fun Forecast(f: Forecast) {
    val c = f.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(WeatherCode.emoji(c.code, c.isDay), fontSize = 46.sp)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text("${c.tempC.roundToInt()}°C", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text("${WeatherCode.text(c.code)} · feels ${c.feelsC.roundToInt()}°", style = MaterialTheme.typography.bodyMedium)
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Stat("Wind", "${c.windKmh.roundToInt()} km/h ${WeatherCode.compass(c.windDir)}")
        Stat("Gusts", "${c.gustKmh.roundToInt()} km/h")
        Stat("Humidity", "${c.humidity}%")
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Stat("Clouds", "${c.cloudPct}%")
        Stat("Rain now", "${"%.1f".format(c.precipMm)} mm")
        Stat("Pressure", "${c.pressureHpa.roundToInt()} hPa")
    }
    Spacer(Modifier.height(12.dp))
    Text("Next 24 hours", style = MaterialTheme.typography.labelLarge)
    LazyRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(f.hours) { h ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(48.dp)) {
                Text(h.time.format(hm), style = MaterialTheme.typography.labelSmall)
                Text(WeatherCode.emoji(h.code, h.time.hour in 7..18), fontSize = 20.sp)
                Text("${h.tempC.roundToInt()}°", style = MaterialTheme.typography.bodyMedium)
                Text("${h.precipProb}%", style = MaterialTheme.typography.labelSmall, color = Color(0xFF60A5FA))
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    f.days.forEach { d ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(d.date.format(dayFmt), Modifier.width(92.dp), style = MaterialTheme.typography.bodyMedium)
            Text(WeatherCode.emoji(d.code), fontSize = 20.sp, modifier = Modifier.width(32.dp))
            Text(WeatherCode.text(d.code), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text("${d.precipProb}%", Modifier.width(40.dp), style = MaterialTheme.typography.labelSmall, color = Color(0xFF60A5FA))
            Text("${d.minC.roundToInt()}° / ${d.maxC.roundToInt()}°", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
    }
    f.days.firstOrNull()?.let {
        Text("Sunrise ${it.sunrise} · Sunset ${it.sunset} (${f.timezone})", Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------- Live weather satellite, with animation ----------

private val satZooms = listOf(400.0 to "Close", 1200.0 to "Region", 3500.0 to "Wide")

@Composable
private fun WeatherSatCard(place: Place, open: (Viewable) -> Unit) {
    val ctx = LocalContext.current
    val sat = GeoSat.forLon(place.lon)
    var zoom by remember { mutableIntStateOf(1) }
    var animate by remember { mutableStateOf(false) }
    var stamp by remember { mutableStateOf(Instant.now()) }
    val box = Geo.box(place.lat, place.lon, satZooms[zoom].first, aspect = 4.0 / 3)
    val frames = remember(sat, stamp) { Times.frames(stamp, 12, sat.stepMin, sat.latencyMin) }
    val latestUrl = Snapshots.weatherSat(sat, box, 800, 600, frames.last())

    Section("Live weather satellite", "${sat.title} · ${sat.credit} · every ${sat.stepMin} min") {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            satZooms.forEachIndexed { i, (_, label) -> FilterChip(selected = zoom == i, onClick = { zoom = i }, label = { Text(label) }) }
        }
        Spacer(Modifier.height(6.dp))
        if (!animate) {
            NetImage(latestUrl, aspect = 4f / 3) { open(Viewable.Url(latestUrl, "${sat.title} ${localTime(frames.last())}")) }
            Text("Picture time: ${localTime(frames.last())} (your time)", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
        } else {
            SatAnimation(ctx, frames.map { it to Snapshots.weatherSat(sat, box, 800, 600, it) })
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { animate = !animate }) { Text(if (animate) "Stop" else "▶ Last 2 hours") }
            OutlinedButton(onClick = { stamp = Instant.now() }) { Text("Refresh") }
        }
        if (sat == GeoSat.HIMAWARI) {
            Text("Infrared: bright white = high, cold cloud tops (storms).", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun localTime(t: Instant) = t.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE HH:mm"))

/** Downloads all frames first, then loops them. */
@Composable
private fun SatAnimation(ctx: Context, frames: List<Pair<Instant, String>>) {
    var loaded by remember(frames) { mutableStateOf<List<Pair<Instant, android.graphics.Bitmap>>>(emptyList()) }
    var progress by remember(frames) { mutableIntStateOf(0) }
    var index by remember(frames) { mutableIntStateOf(0) }
    LaunchedEffect(frames) {
        val out = mutableListOf<Pair<Instant, android.graphics.Bitmap>>()
        frames.forEach { (t, url) ->
            val r = ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(url).allowHardware(false).build())
            ((r as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap?.let { out += t to it }
            progress++
        }
        loaded = out
    }
    LaunchedEffect(loaded) {
        while (loaded.isNotEmpty()) {
            delay(if (index == loaded.lastIndex) 1500 else 450)
            index = (index + 1) % loaded.size
        }
    }
    if (loaded.isEmpty()) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(RoundedCornerShape(12.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
            Busy(text = if (progress < frames.size) "Loading frame ${progress + 1} of ${frames.size}…" else "No frames available")
        }
    } else {
        val (t, bmp) = loaded[index.coerceIn(0, loaded.lastIndex)]
        Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
        Text("${localTime(t)}  (${index + 1}/${loaded.size})", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
}

// ---------- Daily photo from orbit ----------

private val dailyZooms = listOf(100.0 to "100 km", 300.0 to "300 km", 1000.0 to "1000 km")

@Composable
private fun DailyPhotoCard(place: Place, open: (Viewable) -> Unit) {
    var date by remember { mutableStateOf(Times.yesterdayUtc()) }
    var zoom by remember { mutableIntStateOf(1) }
    var noaa21 by remember { mutableStateOf(false) }
    val box = Geo.box(place.lat, place.lon, dailyZooms[zoom].first)
    val url = Snapshots.dailyPhoto(box, 900, 900, date, noaa21)
    Section("Daily photo from orbit", "NASA VIIRS on ${if (noaa21) "NOAA-21" else "NOAA-20"} · one picture a day · 375 m") {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            dailyZooms.forEachIndexed { i, (_, label) -> FilterChip(selected = zoom == i, onClick = { zoom = i }, label = { Text(label) }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { date = date.minusDays(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Day before") }
            Text(date.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy")), Modifier.weight(1f), textAlign = TextAlign.Center)
            IconButton(onClick = { date = date.plusDays(1) }, enabled = date < Times.yesterdayUtc().plusDays(1)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Day after")
            }
        }
        NetImage(url) { open(Viewable.Url(url, "VIIRS true colour, $date")) }
        AssistChip(onClick = { noaa21 = !noaa21 }, label = { Text(if (noaa21) "Show NOAA-20 pass" else "Try the NOAA-21 pass") }, modifier = Modifier.padding(top = 6.dp))
        Text("Black stripes are gaps between orbits. Today's picture fills in during the day.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------- Sentinel-2 cloudless ----------

private val s2Zooms = listOf(2.0 to "2 km", 5.0 to "5 km", 12.0 to "12 km", 30.0 to "30 km")

@Composable
private fun CloudlessCard(place: Place, open: (Viewable) -> Unit) {
    var zoom by remember { mutableIntStateOf(1) }
    val box = Geo.box(place.lat, place.lon, s2Zooms[zoom].first)
    val url = Snapshots.sentinelCloudless(box, 1024, 1024)
    Section("Detailed photo (10 m)", "Sentinel-2 cloudless mosaic by EOX · no clouds · updated yearly") {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            s2Zooms.forEachIndexed { i, (_, label) -> FilterChip(selected = zoom == i, onClick = { zoom = i }, label = { Text(label) }) }
        }
        Spacer(Modifier.height(6.dp))
        NetImage(url) { open(Viewable.Url(url, "Sentinel-2 cloudless, ${s2Zooms[zoom].second} wide")) }
    }
}

// ---------- Copernicus recent Sentinel-2 ----------

private val copZooms = listOf(3.0 to "3 km", 10.0 to "10 km", 25.0 to "25 km")

@Composable
private fun CopernicusCard(vm: EarthViewModel, open: (Viewable) -> Unit) {
    Section("Recent Sentinel-2 photos", "Copernicus Data Space · a new pass every 2–5 days · 10 m") {
        if (!vm.copernicusReady) {
            Text("See real recent photos of this place (not a mosaic). This needs a free Copernicus account: " +
                "add its client ID and secret in Settings.", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { vm.tab = Tab.SETTINGS }) { Text("Open Settings") }
            return@Section
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            copZooms.forEach { (km, label) ->
                FilterChip(selected = vm.copWidthKm == km, onClick = { vm.setCopZoom(km) }, label = { Text(label) })
            }
        }
        when (val s = vm.scenes) {
            Load.Idle -> TextButton(onClick = { vm.loadScenes() }) { Text("Find recent passes") }
            Load.Loading -> Busy(text = "Finding Sentinel-2 passes…")
            is Load.Failed -> { ErrorText(s.message); TextButton(onClick = { vm.loadScenes() }) { Text("Try again") } }
            is Load.Done -> {
                if (s.value.isEmpty()) Text("No passes in the last 45 days.")
                LazyRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(s.value, key = { it.date.toString() }) { sc ->
                        FilterChip(
                            selected = vm.scene?.date == sc.date,
                            onClick = { vm.loadCopPhoto(sc) },
                            label = { Text("${sc.date.format(dayFmt)} · ☁ ${sc.cloudPct.roundToInt()}%") },
                        )
                    }
                }
            }
        }
        when (val p = vm.copPhoto) {
            Load.Idle -> {}
            Load.Loading -> Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) { Busy(text = "Making the picture…") }
            is Load.Failed -> ErrorText(p.message)
            is Load.Done -> {
                val caption = "Sentinel-2, ${vm.scene?.date ?: ""}"
                Image(p.value.asImageBitmap(), null,
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable { open(Viewable.Bmp(p.value, caption)) },
                    contentScale = ContentScale.Crop)
                Text("Contains modified Copernicus Sentinel data ${vm.scene?.date?.year ?: ""}", Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

