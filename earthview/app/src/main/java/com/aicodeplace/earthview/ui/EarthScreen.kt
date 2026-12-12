package com.aicodeplace.earthview.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import com.aicodeplace.earthview.EarthViewModel
import com.aicodeplace.earthview.Load
import com.aicodeplace.earthview.core.EpicKind
import com.aicodeplace.earthview.core.Place
import com.aicodeplace.earthview.core.fmtCoords
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy")
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

/** The whole sunlit Earth from NASA's EPIC camera, 1.5 million km away. */
@Composable
fun EarthScreen(vm: EarthViewModel, open: (Viewable) -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("The whole Earth", style = MaterialTheme.typography.headlineSmall)
                Text("NASA EPIC camera on DSCOVR, 1.5 million km away", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EpicKind.entries.forEach { k ->
                FilterChip(selected = vm.epicKind == k, onClick = { if (vm.epicKind != k) vm.loadEpic(k, vm.epicDate) }, label = { Text(k.title) })
            }
        }
        // Day picker
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.epicStep(older = true) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier day") }
            Text(vm.epicDate?.format(dayFmt) ?: "Latest", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton(onClick = { vm.epicStep(older = false) }, enabled = vm.epicHasNewer) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later day")
            }
        }
        when (val s = vm.epicImages) {
            Load.Idle, Load.Loading -> Busy(Modifier.height(360.dp), "Loading pictures of Earth…")
            is Load.Failed -> {
                ErrorText(s.message)
                Button(onClick = { vm.loadEpic() }, Modifier.padding(12.dp)) { Text("Try again") }
            }
            is Load.Done -> if (s.value.isEmpty()) {
                Text("No pictures for this day. Try an earlier day.", Modifier.padding(16.dp))
            } else EpicPager(vm, s.value, open)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "EPIC takes 10–20 pictures a day as the Earth turns. Swipe to watch it rotate; tap for full size. " +
                "Pictures reach NASA 1–2 days after they are taken.",
            Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EpicPager(vm: EarthViewModel, imgs: List<com.aicodeplace.earthview.core.EpicImage>, open: (Viewable) -> Unit) {
    val epic = vm.epic
    val kind = vm.epicKind
    val pager = rememberPagerState(pageCount = { imgs.size })
    val thumbs = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var playing by remember(imgs) { mutableStateOf(false) }
    val ctx = LocalContext.current

    // Pre-load every picture of the day so playing is smooth.
    LaunchedEffect(imgs, kind) {
        imgs.forEach { ctx.imageLoader.enqueue(ImageRequest.Builder(ctx).data(epic.imageUrl(kind, it)).build()) }
    }
    LaunchedEffect(playing) {
        while (playing) {
            delay(700)
            pager.animateScrollToPage((pager.currentPage + 1) % imgs.size)
        }
    }
    LaunchedEffect(pager.currentPage) { thumbs.animateScrollToItem((pager.currentPage - 2).coerceAtLeast(0)) }

    HorizontalPager(pager, Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp), pageSpacing = 8.dp) { i ->
        val img = imgs[i]
        AsyncImage(
            model = epic.imageUrl(kind, img),
            contentDescription = img.caption,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.Black)
                .clickable { open(Viewable.Url(epic.imageUrl(kind, img, "png"), "EPIC ${img.time.format(dayFmt)} ${img.time.format(timeFmt)} UTC")) },
        )
    }
    val cur = imgs[pager.currentPage.coerceIn(0, imgs.lastIndex)]
    val local = cur.time.atZone(ZoneOffset.UTC).withZoneSameInstant(ZoneId.systemDefault())
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${cur.time.format(timeFmt)} UTC  ·  ${local.format(timeFmt)} your time", style = MaterialTheme.typography.titleMedium)
            Text("Centre of the picture: ${fmtCoords(cur.lat, cur.lon)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${pager.currentPage + 1} of ${imgs.size}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Button(onClick = { playing = !playing }) { Text(if (playing) "❚❚ Pause" else "▶ Play") }
    }
    LazyRow(state = thumbs, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(imgs) { i, img ->
            val sel = i == pager.currentPage
            Box(
                Modifier.size(64.dp).clip(CircleShape)
                    .border(BorderStroke(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline), CircleShape)
                    .clickable { playing = false; scope.launch { pager.animateScrollToPage(i) } },
            ) {
                AsyncImage(epic.imageUrl(kind, img, "thumbs"), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
    }
    OutlinedButton(
        onClick = { vm.choose(Place("Centre of EPIC picture", cur.lat, cur.lon)) },
        Modifier.padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth(),
    ) { Text("Weather and photos at the centre of this picture") }
}
