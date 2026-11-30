package com.aicodeplace.files.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.files.core.Paths
import com.aicodeplace.files.data.FileKind

/** Colour per file kind, used for icons and tiles. */
fun kindColor(kind: FileKind): Color = when (kind) {
    FileKind.Folder -> Color(0xFF60A5FA)
    FileKind.Image, FileKind.Gif -> Color(0xFF34D399)
    FileKind.Video -> Color(0xFFF472B6)
    FileKind.Audio -> Color(0xFFA78BFA)
    FileKind.Document -> Color(0xFFFBBF24)
    FileKind.Archive -> Color(0xFFFB923C)
    FileKind.Apk -> Color(0xFF4ADE80)
    FileKind.Other -> Color(0xFF94A3B8)
}

/** Drawn icons (no icon font needed): a folder shape, or a page with the file's extension. */
@Composable
fun FileIcon(kind: FileKind, name: String, size: Dp = 40.dp) {
    val color = kindColor(kind)
    if (kind == FileKind.Folder) {
        FolderGlyph(color, Modifier.size(size))
        return
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = size * 0.12f)) {
            val w = this.size.width; val h = this.size.height
            val fold = w * 0.3f
            val page = Path().apply {
                moveTo(0f, 6f); quadraticTo(0f, 0f, 6f, 0f)
                lineTo(w - fold, 0f); lineTo(w, fold); lineTo(w, h - 6f)
                quadraticTo(w, h, w - 6f, h); lineTo(6f, h); quadraticTo(0f, h, 0f, h - 6f); close()
            }
            drawPath(page, color.copy(alpha = 0.22f))
            drawPath(page, color, style = Stroke(width = 2.5f))
            drawPath(Path().apply { moveTo(w - fold, 0f); lineTo(w - fold, fold); lineTo(w, fold) }, color, style = Stroke(width = 2.5f))
        }
        val ext = Paths.extension(name).uppercase().take(4)
        if (ext.isNotEmpty()) {
            Text(ext, color = color, fontSize = (size.value * 0.22f).sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = size * 0.18f))
        }
    }
}

@Composable
fun FolderGlyph(color: Color, modifier: Modifier) {
    Canvas(modifier.padding(2.dp)) {
        val w = size.width; val h = size.height
        val top = h * 0.18f
        val tab = Path().apply {
            moveTo(0f, top + 4f); lineTo(0f, top); quadraticTo(0f, top - 4f, 4f, top - 4f)
            lineTo(w * 0.38f, top - 4f); lineTo(w * 0.48f, top + h * 0.1f); lineTo(w, top + h * 0.1f); lineTo(w, top + 8f); close()
        }
        drawPath(tab, color.copy(alpha = 0.75f))
        drawRoundRect(color, topLeft = Offset(0f, top + h * 0.1f), size = Size(w, h * 0.72f - h * 0.1f + top * 0.4f), cornerRadius = CornerRadius(6f, 6f))
    }
}

/** Rounded tile with a short label, e.g. "SMB" / "NFS" for servers. */
@Composable
fun LabelTile(label: String, color: Color, size: Dp = 44.dp) {
    Box(
        Modifier.size(size).background(color.copy(alpha = 0.18f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.27f).sp)
    }
}

/** A simple phone / SD card outline for storage volumes. */
@Composable
fun StorageGlyph(removable: Boolean, color: Color, size: Dp = 44.dp) {
    Box(Modifier.size(size).background(color.copy(alpha = 0.18f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size * 0.55f)) {
            val w = this.size.width; val h = this.size.height
            if (removable) {
                val p = Path().apply { moveTo(w * 0.15f, 0f); lineTo(w * 0.85f, 0f); lineTo(w * 0.85f, h); lineTo(0f, h); lineTo(0f, h * 0.25f); close() }
                drawPath(p, color, style = Stroke(width = 3f))
                for (i in 0..2) drawLine(color, Offset(w * (0.35f + i * 0.17f), h * 0.1f), Offset(w * (0.35f + i * 0.17f), h * 0.3f), strokeWidth = 3f)
            } else {
                drawRoundRect(color, topLeft = Offset(w * 0.18f, 0f), size = Size(w * 0.64f, h), cornerRadius = CornerRadius(6f, 6f), style = Stroke(width = 3f))
                drawLine(color, Offset(w * 0.42f, h * 0.88f), Offset(w * 0.58f, h * 0.88f), strokeWidth = 3f)
            }
        }
    }
}
