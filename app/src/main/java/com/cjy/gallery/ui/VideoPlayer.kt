package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

fun formatTime(ms: Long): String {
    if (ms < 0) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

/** Extracts and caches preview frames for scrubbing, Samsung-Gallery style. */
class FrameExtractor(
    context: android.content.Context,
    uri: Uri,
    headers: Map<String, String> = emptyMap()
) {
    private val retriever = MediaMetadataRetriever()
    private val cache = LruCache<Long, Bitmap>(64)
    @Volatile private var ready = false

    init {
        try {
            if (uri.scheme == "http" || uri.scheme == "https") {
                retriever.setDataSource(uri.toString(), headers)
            } else {
                retriever.setDataSource(context, uri)
            }
            ready = true
        } catch (e: Exception) {
            ready = false
        }
    }

    /** Frame at [positionMs], bucketed to 250ms for cache reuse. Returns null on failure. */
    fun frameAt(positionMs: Long): Bitmap? {
        if (!ready) return null
        val bucket = positionMs / 250
        cache.get(bucket)?.let { return it }
        return try {
            val bmp = retriever.getFrameAtTime(
                positionMs * 1000,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            ) ?: return null
            val scaled = if (bmp.width > 480) {
                val ratio = 480f / bmp.width
                Bitmap.createScaledBitmap(bmp, 480, (bmp.height * ratio).roundToInt(), true)
            } else bmp
            cache.put(bucket, scaled)
            scaled
        } catch (e: Exception) {
            null
        }
    }

    fun release() {
        runCatching { retriever.release() }
        cache.evictAll()
    }
}

@Composable
fun VideoPlayer(
    uri: Uri,
    modifier: Modifier = Modifier,
    autoPlay: Boolean = true,
    headers: Map<String, String> = emptyMap(),
    onFullscreen: () -> Unit = {}
) {
    val context = LocalContext.current
    val player = remember(uri) {
        val dataSourceFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
        val mediaSourceFactory =
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
                .setDataSourceFactory(dataSourceFactory)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .build().apply {
                setMediaItem(ExoMediaItem.fromUri(uri))
                prepare()
                playWhenReady = autoPlay
            }
    }
    val extractor = remember(uri) { FrameExtractor(context, uri, headers) }

    var isPlaying by remember { mutableStateOf(autoPlay) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var muted by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }

    // Scrub state
    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var scrubBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var wasPlayingBeforeScrub by remember { mutableStateOf(false) }
    var filmstrip by remember { mutableStateOf<List<Bitmap?>>(emptyList()) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    durationMs = player.duration.coerceAtLeast(0)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    DisposableEffect(extractor) {
        onDispose { extractor.release() }
    }

    // Position ticker
    LaunchedEffect(player, scrubbing) {
        while (true) {
            if (!scrubbing) {
                positionMs = player.currentPosition.coerceAtLeast(0)
                if (durationMs <= 0) durationMs = player.duration.coerceAtLeast(0)
            }
            delay(200)
        }
    }

    // Build filmstrip once duration is known
    LaunchedEffect(durationMs) {
        if (durationMs > 0 && filmstrip.isEmpty()) {
            filmstrip = withContext(Dispatchers.IO) {
                val count = 20
                (0 until count).map { i ->
                    extractor.frameAt(durationMs * i / count)
                }
            }
        }
    }

    // While scrubbing: fetch preview frame + live-seek (throttled by bucket change)
    LaunchedEffect(scrubbing, scrubFraction) {
        if (scrubbing && durationMs > 0) {
            val target = (durationMs * scrubFraction).toLong()
            val bmp = withContext(Dispatchers.IO) { extractor.frameAt(target) }
            if (bmp != null) scrubBitmap = bmp
            player.seekTo(target)
        }
    }

    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Live frame preview overlay while scrubbing (follows the finger)
        if (scrubbing && scrubBitmap != null) {
            Image(
                bitmap = scrubBitmap!!.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Double-tap sides: -10s / +10s ; single tap toggles play
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .pointerInput(player) {
                        detectTapGestures(
                            onTap = { if (player.isPlaying) player.pause() else player.play() },
                            onDoubleTap = {
                                player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0))
                            }
                        )
                    }
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .pointerInput(player) {
                        detectTapGestures(
                            onTap = { if (player.isPlaying) player.pause() else player.play() },
                            onDoubleTap = {
                                player.seekTo(
                                    (player.currentPosition + 10_000).coerceAtMost(durationMs)
                                )
                            }
                        )
                    }
            )
        }

        // Center play indicator when paused
        if (!isPlaying && !scrubbing) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "播放",
                    tint = Color.White,
                    modifier = Modifier.size(44.dp)
                )
            }
        }

        // Bottom controls
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            // Filmstrip
            if (filmstrip.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().height(28.dp)) {
                    filmstrip.forEach { bmp ->
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).height(28.dp)
                            )
                        } else {
                            Box(Modifier.weight(1f).height(28.dp).background(Color.DarkGray))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            ScrubBar(
                fraction = if (scrubbing) scrubFraction
                else if (durationMs > 0) positionMs.toFloat() / durationMs else 0f,
                previewBitmap = if (scrubbing) scrubBitmap else null,
                previewTimeMs = (durationMs * scrubFraction).toLong(),
                onScrubStart = { f ->
                    wasPlayingBeforeScrub = player.isPlaying
                    player.pause()
                    scrubbing = true
                    scrubFraction = f
                },
                onScrub = { f -> scrubFraction = f },
                onScrubEnd = { f ->
                    scrubbing = false
                    player.seekTo((durationMs * f).toLong())
                    if (wasPlayingBeforeScrub) player.play()
                }
            )

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    if (player.isPlaying) player.pause() else player.play()
                }) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        tint = Color.White
                    )
                }
                Text(
                    "${formatTime(if (scrubbing) (durationMs * scrubFraction).toLong() else positionMs)} / ${formatTime(durationMs)}",
                    color = Color.White,
                    fontSize = 13.sp
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    speed = when (speed) {
                        0.5f -> 1f
                        1f -> 1.5f
                        1.5f -> 2f
                        else -> 0.5f
                    }
                    player.setPlaybackSpeed(speed)
                }) {
                    Text("${speed}x", color = Color.White, fontSize = 13.sp)
                }
                IconButton(onClick = {
                    muted = !muted
                    player.volume = if (muted) 0f else 1f
                }) {
                    Icon(
                        if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        contentDescription = "静音",
                        tint = Color.White
                    )
                }
                IconButton(onClick = onFullscreen) {
                    Icon(
                        Icons.Filled.Fullscreen,
                        contentDescription = "全屏",
                        tint = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun ScrubBar(
    fraction: Float,
    previewBitmap: Bitmap?,
    previewTimeMs: Long,
    onScrubStart: (Float) -> Unit,
    onScrub: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit
) {
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        var dragFraction by remember { mutableFloatStateOf(fraction) }
        val shown = if (previewBitmap != null) dragFraction else fraction

        // Preview bubble following the finger
        if (previewBitmap != null) {
            val bubbleW = 120.dp
            val xPx = (widthPx * shown).roundToInt() -
                with(density) { (bubbleW / 2).toPx() }.roundToInt()
            Column(
                Modifier
                    .offset { IntOffset(xPx.coerceIn(0, (widthPx - with(density) { bubbleW.toPx() }).roundToInt().coerceAtLeast(0)), 0) }
                    .width(bubbleW),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    bitmap = previewBitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(bubbleW)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(8.dp))
                )
                Text(formatTime(previewTimeMs), color = Color.White, fontSize = 11.sp)
            }
        }

        // Track + thumb + gestures
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(widthPx) {
                    detectTapGestures { offset ->
                        val f = (offset.x / widthPx).coerceIn(0f, 1f)
                        dragFraction = f
                        onScrubStart(f)
                        onScrubEnd(f)
                    }
                }
                .pointerInput(widthPx) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val f = (offset.x / widthPx).coerceIn(0f, 1f)
                            dragFraction = f
                            onScrubStart(f)
                        },
                        onDragEnd = { onScrubEnd(dragFraction) },
                        onDragCancel = { onScrubEnd(dragFraction) }
                    ) { change, _ ->
                        change.consume()
                        val f = (change.position.x / widthPx).coerceIn(0f, 1f)
                        dragFraction = f
                        onScrub(f)
                    }
                }
        ) {
            // Track
            Box(
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.35f))
            )
            // Progress
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(shown.coerceIn(0f, 1f))
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF7C4DFF))
            )
            // Thumb
            val thumbX = (widthPx * shown).roundToInt() - with(density) { 8.dp.toPx() }.roundToInt()
            Box(
                Modifier
                    .offset { IntOffset(thumbX, 0) }
                    .align(Alignment.CenterStart)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}
