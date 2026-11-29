package com.aicodeplace.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.gallery.data.Album

private val Scrim = Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xCC000000))

/** Folder cards: cover photo with the name and count over a soft dark gradient. */
@Composable
fun AlbumsScreen(
    albums: List<Album>,
    state: LazyGridState,
    contentPadding: PaddingValues,
    onOpen: (Album) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp),
        state = state,
        contentPadding = PaddingValues(
            start = 14.dp, end = 14.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(albums, key = { it.id }) { album ->
            Box(
                Modifier.fillMaxWidth().aspectRatio(0.85f).clip(RoundedCornerShape(18.dp)).clickable { onOpen(album) },
            ) {
                Thumbnail(album.cover, 448, Modifier.fillMaxSize(), badges = false)
                Box(Modifier.fillMaxSize().background(Scrim))
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                    Text(
                        album.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text("%,d".format(album.count), color = Color(0xCCFFFFFF), fontSize = 13.sp)
                }
            }
        }
    }
}
