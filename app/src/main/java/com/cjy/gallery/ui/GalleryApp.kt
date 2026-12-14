package com.cjy.gallery.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private enum class Tab { PHOTOS, ALBUMS, ORGANIZE, CLOUD, TRASH }

private enum class OrganizeFilter { ALL, SCREENSHOTS, VIDEOS, PHOTOS }

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GalleryApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hasPermission by remember { mutableStateOf(checkMediaPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasPermission = result.values.any { it } || checkMediaPermission(context)
    }

    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var trashed by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var scanning by remember { mutableStateOf(false) }
    var scannedCount by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var showDuplicates by remember { mutableStateOf(false) }
    var networkItem by remember { mutableStateOf<MediaItem?>(null) }
    var tab by remember { mutableStateOf(Tab.PHOTOS) }
    var viewerIndex by remember { mutableIntStateOf(-1) }
    var albumFilter by remember { mutableStateOf<Long?>(null) }
    var organizeFilter by remember { mutableStateOf(OrganizeFilter.ALL) }
    var organizeAlbum by remember { mutableStateOf<Long?>(null) }
    var organizeMonth by remember { mutableStateOf<String?>(null) }
    var showManageMediaTip by remember { mutableStateOf(false) }

    // PendingIntent (consent) launcher for trash/favorite/delete/write requests
    var afterConsent by remember { mutableStateOf<(() -> Unit)?>(null) }
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            MediaRepository.retryPendingMove(context)
            afterConsent?.invoke()
        }
        afterConsent = null
        scope.launch { reloadAll(context, { items = it }, { trashed = it }) }
    }

    fun launchConsent(pending: android.app.PendingIntent?, after: (() -> Unit)? = null) {
        if (pending == null) {
            after?.invoke()
            scope.launch { reloadAll(context, { items = it }, { trashed = it }) }
        } else {
            afterConsent = after
            consentLauncher.launch(
                IntentSenderRequest.Builder(pending.intentSender).build()
            )
        }
    }

    fun runFolderScan() {
        scope.launch {
            scanning = true
            scannedCount = 0
            try {
                val index = com.cjy.gallery.data.IndexDb(context)
                val collected = mutableListOf<com.cjy.gallery.data.ScannedFile>()
                suspend fun absorb(batch: List<com.cjy.gallery.data.ScannedFile>) {
                    collected += batch
                    scannedCount = collected.size
                    items = MediaRepository.mergeScanned(items, collected)
                }
                if (GallerySettings.scanDownloads(context)) {
                    com.cjy.gallery.data.FileScanner.scanFileDirs(
                        com.cjy.gallery.data.FileScanner.downloadDirs(), index
                    ) { batch -> absorb(batch) }
                }
                GallerySettings.safTrees(context).forEach { tree ->
                    com.cjy.gallery.data.FileScanner.scanSafTree(
                        context, android.net.Uri.parse(tree)
                    ) { batch -> absorb(batch) }
                }
            } catch (e: Exception) {
                // scan is best-effort; MediaStore library remains usable
            }
            scanning = false
        }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            loading = true
            reloadAll(context, { items = it }, { trashed = it })
            loading = false
            if (!MediaRepository.canManageMedia(context)) showManageMediaTip = true
            if (GallerySettings.autoScan(context)) runFolderScan()
        }
    }

    // Material 3 Expressive: dynamic color (Material You) dark scheme, matte tonal surfaces
    val colorScheme = if (Build.VERSION.SDK_INT >= 31) {
        androidx.compose.material3.dynamicDarkColorScheme(context)
    } else {
        androidx.compose.material3.darkColorScheme()
    }
    MaterialTheme(colorScheme = colorScheme) {
        if (!hasPermission) {
            PermissionScreen(onRequest = {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO
                    )
                )
            })
            return@MaterialTheme
        }

        if (showSettings) {
            SettingsScreen(
                onClose = { showSettings = false },
                onRescan = {
                    showSettings = false
                    scope.launch {
                        reloadAll(context, { items = it }, { trashed = it })
                        runFolderScan()
                    }
                },
                onOpenDuplicates = {
                    showSettings = false
                    showDuplicates = true
                },
                onOpenNetworkVideo = { url ->
                    showSettings = false
                    networkItem = networkVideoItem(url)
                }
            )
            return@MaterialTheme
        }

        if (showDuplicates) {
            DuplicatesScreen(
                items = items,
                onClose = { showDuplicates = false },
                onTrashItems = { toTrash ->
                    val mediaStoreUris = toTrash
                        .filter { it.uri.scheme == "content" }
                        .map { it.uri }
                    if (mediaStoreUris.isNotEmpty()) {
                        launchConsent(
                            MediaRepository.trashRequest(context, mediaStoreUris, true)
                        )
                    }
                    // File-based items: move into app trash dir (recoverable by file)
                    scope.launch(Dispatchers.IO) {
                        val trashDir = java.io.File(
                            context.getExternalFilesDir(null), "trash"
                        ).apply { mkdirs() }
                        toTrash.filter { it.filePath != null && it.uri.scheme != "content" }
                            .forEach { item ->
                                runCatching {
                                    val src = java.io.File(item.filePath!!)
                                    src.renameTo(
                                        java.io.File(
                                            trashDir,
                                            "${System.currentTimeMillis()}_${src.name}"
                                        )
                                    )
                                }
                            }
                        reloadAll(context, { items = it }, { trashed = it })
                    }
                }
            )
            return@MaterialTheme
        }

        networkItem?.let { net ->
            ViewerScreen(
                items = listOf(net),
                startIndex = 0,
                onClose = { networkItem = null },
                onTrash = { networkItem = null },
                onFavorite = {}
            )
            return@MaterialTheme
        }

        if (viewerIndex >= 0) {
            ViewerScreen(
                items = items,
                startIndex = viewerIndex,
                onClose = { viewerIndex = -1 },
                onTrash = { item ->
                    launchConsent(MediaRepository.trashRequest(context, listOf(item.uri), true))
                },
                onFavorite = { item ->
                    launchConsent(
                        MediaRepository.favoriteRequest(
                            context, listOf(item.uri), !item.isFavorite
                        )
                    )
                }
            )
            return@MaterialTheme
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when (tab) {
                                Tab.PHOTOS -> "照片"
                                Tab.ALBUMS -> "相册"
                                Tab.ORGANIZE -> "整理"
                                Tab.CLOUD -> "云盘"
                                Tab.TRASH -> "回收站"
                            }
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Black,
                        titleContentColor = Color.White
                    ),
                    actions = {
                        if (scanning) {
                            Text(
                                "正在扫描… $scannedCount",
                                color = Color.Gray, fontSize = 12.sp
                            )
                        }
                        IconButton(onClick = { showDuplicates = true }) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = "重复项",
                                tint = Color.White
                            )
                        }
                        IconButton(onClick = { showSettings = true }) {
                            Icon(
                                Icons.Filled.Settings,
                                contentDescription = "设置",
                                tint = Color.White
                            )
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar(containerColor = Color.Black) {
                    NavigationBarItem(
                        selected = tab == Tab.PHOTOS,
                        onClick = { tab = Tab.PHOTOS; albumFilter = null },
                        icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = "照片") },
                        label = { Text("照片") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.ALBUMS,
                        onClick = { tab = Tab.ALBUMS },
                        icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = "相册") },
                        label = { Text("相册") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.ORGANIZE,
                        onClick = { tab = Tab.ORGANIZE },
                        icon = { Icon(Icons.Filled.CleaningServices, contentDescription = "整理") },
                        label = { Text("整理") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.CLOUD,
                        onClick = { tab = Tab.CLOUD },
                        icon = {
                            Icon(
                                androidx.compose.material.icons.Icons.Filled.Cloud,
                                contentDescription = "云盘"
                            )
                        },
                        label = { Text("云盘") }
                    )
                    NavigationBarItem(
                        selected = tab == Tab.TRASH,
                        onClick = { tab = Tab.TRASH },
                        icon = { Icon(Icons.Filled.Delete, contentDescription = "回收站") },
                        label = { Text("回收站") }
                    )
                }
            },
            containerColor = Color.Black
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                if (loading) {
                    androidx.compose.material3.LoadingIndicator(
                        Modifier.align(Alignment.Center)
                    )
                } else when (tab) {
                    Tab.PHOTOS -> {
                        val shown = if (albumFilter == null) items
                        else items.filter { it.bucketId == albumFilter }
                        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                            isRefreshing = scanning,
                            onRefresh = {
                                scope.launch {
                                    reloadAll(context, { items = it }, { trashed = it })
                                    runFolderScan()
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            PhotoGrid(
                                items = shown,
                                onOpen = { item ->
                                    viewerIndex = items.indexOfFirst { it.id == item.id }
                                }
                            )
                        }
                    }
                    Tab.ALBUMS -> AlbumList(
                        items = items,
                        onOpenAlbum = { bucketId ->
                            albumFilter = bucketId
                            tab = Tab.PHOTOS
                        }
                    )
                    Tab.ORGANIZE -> {
                        val filtered = filterForOrganize(
                            items, organizeFilter, organizeAlbum, organizeMonth
                        )
                        Column(Modifier.fillMaxSize()) {
                            OrganizeFilterBar(
                                filter = organizeFilter,
                                onFilter = { organizeFilter = it },
                                albums = MediaRepository.albumsOf(items),
                                selectedAlbum = organizeAlbum,
                                onAlbum = { organizeAlbum = it },
                                months = monthsOf(items),
                                selectedMonth = organizeMonth,
                                onMonth = { organizeMonth = it }
                            )
                            OrganizeMode(
                                items = filtered,
                                albumPaths = MediaRepository.albumsOf(items)
                                    .map { it.name to it.relativePath },
                                onTrash = { item ->
                                    launchConsent(
                                        MediaRepository.trashRequest(
                                            context, listOf(item.uri), true
                                        )
                                    )
                                },
                                onFavorite = { item ->
                                    launchConsent(
                                        MediaRepository.favoriteRequest(
                                            context, listOf(item.uri), true
                                        )
                                    )
                                },
                                onMove = { item, path ->
                                    launchConsent(
                                        MediaRepository.moveToAlbum(
                                            context, listOf(item.uri), path
                                        )
                                    )
                                },
                                onBackup = { item ->
                                    val baidu =
                                        com.cjy.gallery.data.CloudStore.baiduConnected(context)
                                    val drive =
                                        com.cjy.gallery.data.CloudStore.driveConnected(context)
                                    if (!baidu && !drive) {
                                        Toast.makeText(
                                            context,
                                            "先去「云盘」页连接云盘",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        scope.launch {
                                            val err = backupToCloud(
                                                context,
                                                if (baidu) {
                                                    com.cjy.gallery.data.CloudProvider.BAIDU
                                                } else {
                                                    com.cjy.gallery.data.CloudProvider.DRIVE
                                                },
                                                item
                                            )
                                            Toast.makeText(
                                                context,
                                                if (err == null) "已备份到云盘"
                                                else "备份失败：$err",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                },
                                onUndo = { last ->
                                    when (last.action) {
                                        OrganizeAction.TRASH -> launchConsent(
                                            MediaRepository.trashRequest(
                                                context, listOf(last.item.uri), false
                                            )
                                        )
                                        OrganizeAction.FAVORITE -> launchConsent(
                                            MediaRepository.favoriteRequest(
                                                context, listOf(last.item.uri), false
                                            )
                                        )
                                        OrganizeAction.MOVE -> launchConsent(
                                            MediaRepository.moveToAlbum(
                                                context, listOf(last.item.uri), last.fromPath
                                            )
                                        )
                                        OrganizeAction.KEEP -> {}
                                    }
                                },
                                onExit = { tab = Tab.PHOTOS }
                            )
                        }
                    }
                    Tab.CLOUD -> CloudTab()
                    Tab.TRASH -> TrashList(
                        items = trashed,
                        onRestore = { item ->
                            launchConsent(
                                MediaRepository.trashRequest(context, listOf(item.uri), false)
                            )
                        },
                        onDeleteForever = { item ->
                            launchConsent(
                                MediaRepository.deleteRequest(context, listOf(item.uri))
                            )
                        }
                    )
                }
            }
        }

        if (showManageMediaTip) {
            AlertDialog(
                onDismissRequest = { showManageMediaTip = false },
                title = { Text("开启无弹窗整理") },
                text = {
                    Text(
                        "开启「媒体管理」权限后，删除/收藏/移动照片时不用每张都点确认，" +
                            "整理模式会顺滑很多。要去开启吗？"
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showManageMediaTip = false
                        if (Build.VERSION.SDK_INT >= 31) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA)
                                )
                            }
                        }
                    }) { Text("去开启") }
                },
                dismissButton = {
                    TextButton(onClick = { showManageMediaTip = false }) { Text("以后再说") }
                }
            )
        }
    }
}

private suspend fun reloadAll(
    context: android.content.Context,
    setItems: (List<MediaItem>) -> Unit,
    setTrashed: (List<MediaItem>) -> Unit
) {
    setItems(MediaRepository.loadMedia(context, trashedOnly = false))
    setTrashed(MediaRepository.loadMedia(context, trashedOnly = true))
}

private fun checkMediaPermission(context: android.content.Context): Boolean {
    val img = ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_MEDIA_IMAGES
    ) == PackageManager.PERMISSION_GRANTED
    val vid = ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_MEDIA_VIDEO
    ) == PackageManager.PERMISSION_GRANTED
    return img || vid
}

@Composable
private fun PermissionScreen(onRequest: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("娜娜相册需要读取照片和视频", color = Color.White, fontSize = 18.sp)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRequest) { Text("授权") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoGrid(items: List<MediaItem>, onOpen: (MediaItem) -> Unit) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("没有照片", color = Color.Gray)
        }
        return
    }
    val grouped = remember(items) { groupByDate(items) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        grouped.forEach { (label, group) ->
            item(span = { GridItemSpan(3) }) {
                Text(
                    label,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }
            items(group, key = { it.id }) { item ->
                GridThumb(item) { onOpen(item) }
            }
        }
    }
}

@Composable
private fun GridThumb(item: MediaItem, onClick: () -> Unit) {
    val context = LocalContext.current
    var bmp by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.id) {
        bmp = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.loadThumbnail(item.uri, Size(360, 360), null)
            } catch (e: Exception) {
                // File/SAF items: decode or extract a frame directly
                try {
                    if (item.isVideo) {
                        val r = android.media.MediaMetadataRetriever()
                        try {
                            if (item.filePath != null) r.setDataSource(item.filePath)
                            else r.setDataSource(context, item.uri)
                            r.getFrameAtTime(
                                0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                            )
                        } finally {
                            r.release()
                        }
                    } else if (item.filePath != null) {
                        val opts = android.graphics.BitmapFactory.Options()
                            .apply { inSampleSize = 4 }
                        android.graphics.BitmapFactory.decodeFile(item.filePath, opts)
                    } else {
                        context.contentResolver.openInputStream(item.uri)?.use {
                            android.graphics.BitmapFactory.decodeStream(it)
                        }
                    }
                } catch (e2: Exception) {
                    null
                }
            }
        }
    }
    Box(
        Modifier
            .aspectRatio(1f)
            .background(Color.DarkGray)
            .clickable { onClick() }
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!.asImageBitmap(),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (item.isVideo) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(formatTime(item.durationMs), color = Color.White, fontSize = 11.sp)
            }
        }
        if (item.isFavorite) {
            Icon(
                Icons.Filled.Favorite,
                contentDescription = "收藏",
                tint = Color(0xFFFF4081),
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp)
            )
        }
        item.badge?.let { badge ->
            Text(
                badge,
                color = Color.White,
                fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(Color(0xCCB71C1C))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
    }
}

private fun networkVideoItem(url: String): MediaItem {
    val name = url.substringAfterLast("/").substringBefore("?")
        .ifEmpty { "网络视频" }
    return MediaItem(
        id = -(url.hashCode().toLong() and 0x7fffffffL) - 100,
        uri = android.net.Uri.parse(url),
        name = name,
        isVideo = true,
        dateTakenMs = System.currentTimeMillis(),
        dateAddedSec = System.currentTimeMillis() / 1000,
        bucketId = -999,
        bucketName = "网络视频",
        relativePath = "",
        durationMs = 0,
        sizeBytes = 0,
        isFavorite = false,
        isTrashed = false,
        badge = if (url.contains(".m3u8", true)) "网络HLS" else "网络视频",
        playable = true
    )
}

@Composable
private fun AlbumList(items: List<MediaItem>, onOpenAlbum: (Long) -> Unit) {
    val albums = remember(items) { MediaRepository.albumsOf(items) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(albums, key = { it.bucketId }) { album ->
            Column(
                Modifier
                    .padding(4.dp)
                    .clickable { onOpenAlbum(album.bucketId) }
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.DarkGray)
                ) {
                    if (album.coverUri != null) {
                        AsyncImage(
                            model = album.coverUri,
                            contentDescription = album.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(album.name, color = Color.White, fontSize = 15.sp)
                Text("${album.count} 项", color = Color.Gray, fontSize = 12.sp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ViewerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    onClose: () -> Unit,
    onTrash: (MediaItem) -> Unit,
    onFavorite: (MediaItem) -> Unit
) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(initialPage = startIndex) { items.size }
    val current = items.getOrNull(pagerState.currentPage)
    var isFullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(isFullscreen) {
        val activity = context as? Activity ?: return@LaunchedEffect
        activity.requestedOrientation = if (isFullscreen) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            if (item.isVideo) {
                VideoPlayer(
                    uri = item.uri,
                    modifier = Modifier.fillMaxSize(),
                    autoPlay = page == pagerState.currentPage,
                    onFullscreen = { isFullscreen = !isFullscreen },
                    cacheKey = item.cacheKey,
                    filePath = item.filePath,
                    displayName = item.name
                )
            } else {
                ZoomablePhoto(item)
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                current?.name ?: "",
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f)
            )
            if (current != null) {
                BackupButton(current)
                IconButton(onClick = { onFavorite(current) }) {
                    Icon(
                        if (current.isFavorite) Icons.Filled.Favorite
                        else Icons.Filled.FavoriteBorder,
                        contentDescription = "收藏",
                        tint = if (current.isFavorite) Color(0xFFFF4081) else Color.White
                    )
                }
                IconButton(onClick = {
                    onTrash(current)
                    Toast.makeText(context, "已移到回收站", Toast.LENGTH_SHORT).show()
                    onClose()
                }) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun BackupButton(item: MediaItem) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showPicker by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }

    IconButton(
        onClick = {
            val baidu = com.cjy.gallery.data.CloudStore.baiduConnected(context)
            val drive = com.cjy.gallery.data.CloudStore.driveConnected(context)
            when {
                !baidu && !drive -> Toast.makeText(
                    context, "先去「云盘」页连接百度网盘或 Google Drive", Toast.LENGTH_LONG
                ).show()
                baidu && drive -> showPicker = true
                else -> {
                    uploading = true
                    scope.launch {
                        val err = backupToCloud(
                            context,
                            if (baidu) com.cjy.gallery.data.CloudProvider.BAIDU
                            else com.cjy.gallery.data.CloudProvider.DRIVE,
                            item
                        )
                        uploading = false
                        Toast.makeText(
                            context,
                            if (err == null) "已备份到云盘" else "备份失败：$err",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        },
        enabled = !uploading
    ) {
        if (uploading) {
            androidx.compose.material3.LoadingIndicator(Modifier.size(22.dp))
        } else {
            Icon(
                androidx.compose.material.icons.Icons.Filled.CloudUpload,
                contentDescription = "备份到云盘",
                tint = Color.White
            )
        }
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("备份到哪个云盘？") },
            text = {
                Column {
                    TextButton(onClick = {
                        showPicker = false
                        uploading = true
                        scope.launch {
                            val err = backupToCloud(
                                context, com.cjy.gallery.data.CloudProvider.BAIDU, item
                            )
                            uploading = false
                            Toast.makeText(
                                context,
                                if (err == null) "已备份到百度网盘" else "备份失败：$err",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }) { Text("百度网盘") }
                    TextButton(onClick = {
                        showPicker = false
                        uploading = true
                        scope.launch {
                            val err = backupToCloud(
                                context, com.cjy.gallery.data.CloudProvider.DRIVE, item
                            )
                            uploading = false
                            Toast.makeText(
                                context,
                                if (err == null) "已备份到 Google Drive" else "备份失败：$err",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }) { Text("Google Drive") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ZoomablePhoto(item: MediaItem) {
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(item.id) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale <= 1f) Offset.Zero else offset + pan
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        )
    }
}

@Composable
private fun TrashList(
    items: List<MediaItem>,
    onRestore: (MediaItem) -> Unit,
    onDeleteForever: (MediaItem) -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("回收站是空的", color = Color.Gray)
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items(items, key = { it.id }) { item ->
            Column {
                GridThumb(item) {}
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { onRestore(item) }) {
                        Icon(
                            Icons.Filled.RestoreFromTrash,
                            contentDescription = "恢复",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = { onDeleteForever(item) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "彻底删除",
                            tint = Color(0xFFFF5252)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrganizeFilterBar(
    filter: OrganizeFilter,
    onFilter: (OrganizeFilter) -> Unit,
    albums: List<com.cjy.gallery.data.Album>,
    selectedAlbum: Long?,
    onAlbum: (Long?) -> Unit,
    months: List<String>,
    selectedMonth: String?,
    onMonth: (String?) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            rowItems(
                listOf(
                    OrganizeFilter.ALL to "全部",
                    OrganizeFilter.SCREENSHOTS to "截图",
                    OrganizeFilter.VIDEOS to "视频",
                    OrganizeFilter.PHOTOS to "照片"
                )
            ) { (f, label) ->
                FilterChip(
                    selected = filter == f,
                    onClick = { onFilter(f) },
                    label = { Text(label) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                FilterChip(
                    selected = selectedAlbum == null,
                    onClick = { onAlbum(null) },
                    label = { Text("所有相册") }
                )
            }
            rowItems(albums) { album ->
                FilterChip(
                    selected = selectedAlbum == album.bucketId,
                    onClick = { onAlbum(album.bucketId) },
                    label = { Text(album.name) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                FilterChip(
                    selected = selectedMonth == null,
                    onClick = { onMonth(null) },
                    label = { Text("所有月份") }
                )
            }
            rowItems(months) { month ->
                FilterChip(
                    selected = selectedMonth == month,
                    onClick = { onMonth(month) },
                    label = { Text(month) }
                )
            }
        }
    }
}

private fun filterForOrganize(
    items: List<MediaItem>,
    filter: OrganizeFilter,
    album: Long?,
    month: String?
): List<MediaItem> {
    var result = items
    result = when (filter) {
        OrganizeFilter.ALL -> result
        OrganizeFilter.SCREENSHOTS -> result.filter {
            it.bucketName.contains("Screenshot", ignoreCase = true) ||
                it.bucketName.contains("截图") ||
                it.relativePath.contains("Screenshots", ignoreCase = true)
        }
        OrganizeFilter.VIDEOS -> result.filter { it.isVideo }
        OrganizeFilter.PHOTOS -> result.filter { !it.isVideo }
    }
    if (album != null) result = result.filter { it.bucketId == album }
    if (month != null) result = result.filter { monthLabel(it.displayDateMs) == month }
    return result
}

private fun monthsOf(items: List<MediaItem>): List<String> =
    items.map { monthLabel(it.displayDateMs) }.distinct()

private fun monthLabel(ms: Long): String =
    SimpleDateFormat("yyyy年M月", Locale.CHINA).format(ms)

private fun groupByDate(items: List<MediaItem>): List<Pair<String, List<MediaItem>>> {
    val fmt = SimpleDateFormat("yyyy年M月d日", Locale.CHINA)
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    fun label(ms: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = ms }
        return when {
            sameDay(cal, today) -> "今天"
            sameDay(cal, yesterday) -> "昨天"
            else -> fmt.format(ms)
        }
    }
    return items.groupBy { label(it.displayDateMs) }.entries.map { it.key to it.value }
}

private fun sameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
