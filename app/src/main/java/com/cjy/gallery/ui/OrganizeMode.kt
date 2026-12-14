package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Size
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cjy.gallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

enum class OrganizeAction { KEEP, TRASH, FAVORITE, MOVE }

data class LastAction(
    val item: MediaItem,
    val action: OrganizeAction,
    val fromPath: String = "",
    val toPath: String = ""
)

/**
 * Slidebox-style organizer: one item full-screen.
 * Swipe right = keep, swipe left = trash, swipe up = favorite.
 * Buttons mirror the gestures; undo restores the last action.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OrganizeMode(
    items: List<MediaItem>,
    albumPaths: List<Pair<String, String>>, // (display name, relativePath)
    onTrash: (MediaItem) -> Unit,
    onFavorite: (MediaItem) -> Unit,
    onMove: (MediaItem, String) -> Unit,
    onBackup: (MediaItem) -> Unit = {},
    onUndo: (LastAction) -> Unit,
    onExit: () -> Unit
) {
    var index by remember { mutableIntStateOf(0) }
    var lastAction by remember { mutableStateOf<LastAction?>(null) }
    var showAlbumPicker by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val total = items.size
    val current = items.getOrNull(index)

    fun advance(action: OrganizeAction, toPath: String = "") {
        val item = current ?: return
        lastAction = LastAction(item, action, fromPath = item.relativePath, toPath = toPath)
        when (action) {
            OrganizeAction.KEEP -> {}
            OrganizeAction.TRASH -> onTrash(item)
            OrganizeAction.FAVORITE -> onFavorite(item)
            OrganizeAction.MOVE -> onMove(item, toPath)
        }
        offsetX = 0f
        offsetY = 0f
        index++
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        // Top bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onExit) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text("整理模式", color = Color.White, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text(
                if (total == 0) "0/0" else "${(index + 1).coerceAtMost(total)}/$total",
                color = Color.White,
                fontSize = 15.sp
            )
            IconButton(
                onClick = {
                    val la = lastAction ?: return@IconButton
                    onUndo(la)
                    lastAction = null
                    if (index > 0) index--
                },
                enabled = lastAction != null
            ) {
                Icon(
                    Icons.Filled.Undo,
                    contentDescription = "撤销",
                    tint = if (lastAction != null) Color.White else Color.Gray
                )
            }
        }
        androidx.compose.material3.LinearWavyProgressIndicator(
            progress = { if (total == 0) 0f else index.toFloat() / total },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = MaterialTheme.colorScheme.primary
        )

        if (current == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("整理完了 🎉", color = Color.White, fontSize = 22.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onExit) { Text("返回相册") }
                }
            }
            return@Column
        }

        // Card area with swipe gestures
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp)
                .pointerInput(current.id) {
                    detectDragGestures(
                        onDragEnd = {
                            val threshold = 140f
                            when {
                                offsetX > threshold -> advance(OrganizeAction.KEEP)
                                offsetX < -threshold -> advance(OrganizeAction.TRASH)
                                offsetY < -threshold -> advance(OrganizeAction.FAVORITE)
                                else -> {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        },
                        onDragCancel = {
                            offsetX = 0f
                            offsetY = 0f
                        }
                    ) { change, drag ->
                        change.consume()
                        offsetX += drag.x
                        offsetY += drag.y
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val rotation by animateFloatAsState(offsetX / 40f, label = "rot")
            Box(
                Modifier
                    .fillMaxSize()
                    .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                    .graphicsLayer { rotationZ = rotation }
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.DarkGray)
            ) {
                if (current.isVideo) {
                    VideoThumb(current)
                } else {
                    AsyncImage(
                        model = current.uri,
                        contentDescription = current.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                // Swipe hint overlays
                when {
                    offsetX > 60f -> HintBadge("保留", Color(0xFF2E7D32), Alignment.TopStart)
                    offsetX < -60f -> HintBadge("回收站", Color(0xFFC62828), Alignment.TopEnd)
                    offsetY < -60f -> HintBadge("收藏", Color(0xFFAD1457), Alignment.TopCenter)
                }
            }
        }

        Text(
            "${current.name} · ${current.bucketName}",
            color = Color.LightGray,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(8.dp))

        // Action buttons
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ActionButton(Icons.Filled.Delete, "删除", Color(0xFFC62828)) {
                advance(OrganizeAction.TRASH)
            }
            ActionButton(Icons.Filled.Folder, "移动", Color(0xFF1565C0)) {
                showAlbumPicker = true
            }
            ActionButton(
                androidx.compose.material.icons.Icons.Filled.CloudUpload, "备份", Color(0xFF00695C)
            ) {
                onBackup(current)
                advance(OrganizeAction.KEEP)
            }
            ActionButton(Icons.Filled.Favorite, "收藏", Color(0xFFAD1457)) {
                advance(OrganizeAction.FAVORITE)
            }
            ActionButton(Icons.Filled.Check, "保留", Color(0xFF2E7D32)) {
                advance(OrganizeAction.KEEP)
            }
        }
        Text(
            "右滑保留 · 左滑删除 · 上滑收藏",
            color = Color.Gray,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp)
        )
    }

    if (showAlbumPicker) {
        AlbumPickerDialog(
            albums = albumPaths,
            onDismiss = { showAlbumPicker = false },
            onPick = { path ->
                showAlbumPicker = false
                advance(OrganizeAction.MOVE, toPath = path)
            }
        )
    }
}

@Composable
private fun HintBadge(text: String, color: Color, alignment: Alignment) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = alignment) {
        Text(
            text,
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(color.copy(alpha = 0.85f))
                .padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    color: Color,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(color)
                .pointerInput(Unit) {
                    detectDragGestures { _, _ -> }
                },
            contentAlignment = Alignment.Center
        ) {
            IconButton(onClick = onClick, modifier = Modifier.fillMaxSize()) {
                Icon(icon, contentDescription = label, tint = Color.White)
            }
        }
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

@Composable
private fun AlbumPickerDialog(
    albums: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动到相册") },
        text = {
            Column {
                albums.forEach { (name, path) ->
                    TextButton(onClick = { onPick(path) }) {
                        Text(name)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("新建相册名") },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val name = newName.trim()
                    if (name.isNotEmpty()) onPick("Pictures/$name/")
                },
                enabled = newName.isNotBlank()
            ) { Text("新建并移动") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
fun VideoThumb(item: MediaItem) {
    val context = LocalContext.current
    var bmp by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.id) {
        bmp = withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    context.contentResolver.loadThumbnail(item.uri, Size(720, 720), null)
                } else {
                    val opts = BitmapFactory.Options()
                    context.contentResolver.openInputStream(item.uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!.asImageBitmap(),
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CircularProgressIndicator(color = Color.White)
        }
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = "视频",
                tint = Color.White,
                modifier = Modifier.size(36.dp)
            )
        }
        Text(
            formatTime(item.durationMs),
            color = Color.White,
            fontSize = 13.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

fun absFloat(f: Float): Float = abs(f)
