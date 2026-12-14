package com.cjy.gallery.ui

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cjy.gallery.data.BaiduClient
import com.cjy.gallery.data.CloudItem
import com.cjy.gallery.data.CloudProvider
import com.cjy.gallery.data.CloudStore
import com.cjy.gallery.data.DriveClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CloudTab() {
    val context = LocalContext.current
    var baiduConnected by remember { mutableStateOf(CloudStore.baiduConnected(context)) }
    var driveConnected by remember { mutableStateOf(CloudStore.driveConnected(context)) }
    var browsing by remember { mutableStateOf<CloudProvider?>(null) }

    if (browsing != null) {
        CloudBrowser(
            provider = browsing!!,
            onExit = { browsing = null }
        )
        return
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("云盘", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(
            "连接后可以浏览云盘里的照片视频，也可以把手机里的照片备份上去。不连接也不影响本地相册。",
            color = Color.Gray, fontSize = 13.sp
        )

        BaiduConnectCard(
            connected = baiduConnected,
            onConnectedChange = { baiduConnected = it },
            onBrowse = { browsing = CloudProvider.BAIDU }
        )
        DriveConnectCard(
            connected = driveConnected,
            onConnectedChange = { driveConnected = it },
            onBrowse = { browsing = CloudProvider.DRIVE }
        )
    }
}

@Composable
private fun BaiduConnectCard(
    connected: Boolean,
    onConnectedChange: (Boolean) -> Unit,
    onBrowse: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var clientId by remember { mutableStateOf(CloudStore.baiduClientId(context)) }
    var clientSecret by remember { mutableStateOf(CloudStore.baiduClientSecret(context)) }
    var authCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Cloud, contentDescription = null, tint = Color(0xFF4FC3F7))
                Spacer(Modifier.size(8.dp))
                Text("百度网盘", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    if (connected) "已连接" else "未连接",
                    color = if (connected) Color(0xFF69F0AE) else Color.Gray,
                    fontSize = 13.sp
                )
            }
            if (connected) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onBrowse) { Text("浏览云盘") }
                    OutlinedButton(onClick = {
                        CloudStore.clearBaiduTokens(context)
                        onConnectedChange(false)
                    }) { Text("断开") }
                }
            } else {
                Text(
                    "第一次用需要先去百度开放平台注册一个应用（免费）：打开 openapi.baidu.com → " +
                        "登录 → 创建应用（类型选「移动应用」或「网站应用」）→ 拿到 API Key（Client ID）" +
                        "和 Secret Key，粘到下面两个框里。然后点「打开百度登录」，在百度页面登录后会显示一串授权码，粘回来点「连接」。",
                    color = Color.Gray, fontSize = 12.sp
                )
                OutlinedTextField(
                    value = clientId, onValueChange = { clientId = it },
                    label = { Text("Client ID (API Key)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = clientSecret, onValueChange = { clientSecret = it },
                    label = { Text("Client Secret (Secret Key)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            CloudStore.saveBaiduApp(context, clientId, clientSecret)
                            val url = BaiduClient.authorizeUrl(clientId)
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                )
                            }
                        },
                        enabled = clientId.isNotBlank()
                    ) { Text("打开百度登录") }
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://openapi.baidu.com")
                                )
                            )
                        }
                    }) { Text("注册应用") }
                }
                OutlinedTextField(
                    value = authCode, onValueChange = { authCode = it },
                    label = { Text("百度页面显示的授权码") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        CloudStore.saveBaiduApp(context, clientId, clientSecret)
                        busy = true
                        scope.launch {
                            val result = BaiduClient.exchangeCode(context, authCode)
                            busy = false
                            if (result.isSuccess) {
                                onConnectedChange(true)
                                Toast.makeText(context, "百度网盘已连接", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    "连接失败：${result.exceptionOrNull()?.message}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    enabled = !busy && authCode.isNotBlank() && clientId.isNotBlank()
                ) { Text(if (busy) "连接中…" else "连接") }
            }
        }
    }
}

@Composable
private fun DriveConnectCard(
    connected: Boolean,
    onConnectedChange: (Boolean) -> Unit,
    onBrowse: () -> Unit
) {
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }

    val authLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        busy = false
        try {
            val authResult = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(result.data)
            val token = authResult.accessToken
            if (!token.isNullOrEmpty()) {
                CloudStore.saveDriveToken(context, token)
                onConnectedChange(true)
                Toast.makeText(context, "Google Drive 已连接", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "没有拿到授权", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(context, "授权失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Cloud, contentDescription = null, tint = Color(0xFFFFD54F))
                Spacer(Modifier.size(8.dp))
                Text("Google Drive", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    if (connected) "已连接" else "未连接",
                    color = if (connected) Color(0xFF69F0AE) else Color.Gray,
                    fontSize = 13.sp
                )
            }
            if (connected) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onBrowse) { Text("浏览云盘") }
                    OutlinedButton(onClick = {
                        CloudStore.clearDriveToken(context)
                        onConnectedChange(false)
                    }) { Text("断开") }
                }
            } else {
                Text(
                    "用你的 Google 账号登录授权，只读你的照片视频并允许把备份传上去。",
                    color = Color.Gray, fontSize = 12.sp
                )
                Button(
                    onClick = {
                        busy = true
                        val request = AuthorizationRequest.builder()
                            .setRequestedScopes(
                                listOf(
                                    Scope("https://www.googleapis.com/auth/drive.readonly"),
                                    Scope("https://www.googleapis.com/auth/drive.file")
                                )
                            )
                            .build()
                        Identity.getAuthorizationClient(context)
                            .authorize(request)
                            .addOnSuccessListener { authResult ->
                                if (authResult.hasResolution()) {
                                    val pending = authResult.pendingIntent
                                    if (pending != null) {
                                        authLauncher.launch(
                                            IntentSenderRequest.Builder(pending.intentSender)
                                                .build()
                                        )
                                    } else {
                                        busy = false
                                    }
                                } else {
                                    busy = false
                                    val token = authResult.accessToken
                                    if (!token.isNullOrEmpty()) {
                                        CloudStore.saveDriveToken(context, token)
                                        onConnectedChange(true)
                                    }
                                }
                            }
                            .addOnFailureListener { e ->
                                busy = false
                                Toast.makeText(
                                    context, "授权失败：${e.message}", Toast.LENGTH_LONG
                                ).show()
                            }
                    },
                    enabled = !busy
                ) { Text(if (busy) "授权中…" else "连接 Google Drive") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CloudBrowser(provider: CloudProvider, onExit: () -> Unit) {
    val context = LocalContext.current
    // Baidu: path stack; Drive: (id,name) stack
    var baiduPath by remember { mutableStateOf("/") }
    var driveStack by remember { mutableStateOf(listOf("root" to "我的云盘")) }
    var items by remember { mutableStateOf<List<CloudItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var viewerIndex by remember { mutableIntStateOf(-1) }

    suspend fun load() {
        loading = true
        error = null
        val result = when (provider) {
            CloudProvider.BAIDU -> BaiduClient.listDir(context, baiduPath)
            CloudProvider.DRIVE -> DriveClient.listFolder(context, driveStack.last().first)
        }
        result.fold(
            onSuccess = { items = it },
            onFailure = { error = it.message }
        )
        loading = false
    }

    LaunchedEffect(baiduPath, driveStack) { load() }

    val mediaItems = items.filter { !it.isFolder }

    if (viewerIndex >= 0) {
        CloudViewer(
            provider = provider,
            items = mediaItems,
            startIndex = viewerIndex,
            onClose = { viewerIndex = -1 }
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                when (provider) {
                    CloudProvider.BAIDU -> {
                        if (baiduPath == "/") onExit()
                        else baiduPath = baiduPath.trimEnd('/').substringBeforeLast('/', "")
                            .ifEmpty { "/" }
                    }
                    CloudProvider.DRIVE -> {
                        if (driveStack.size <= 1) onExit()
                        else driveStack = driveStack.dropLast(1)
                    }
                }
            }) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                when (provider) {
                    CloudProvider.BAIDU -> "百度网盘 $baiduPath"
                    CloudProvider.DRIVE -> driveStack.last().second
                },
                color = Color.White, fontSize = 15.sp
            )
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
            error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("加载失败：$error", color = Color(0xFFFF8A80), fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { /* reload via key change */ baiduPath = baiduPath }) {
                        Text("重试")
                    }
                }
            }
            items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("这个文件夹里没有照片视频", color = Color.Gray)
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(items, key = { it.id + it.path }) { item ->
                    CloudThumb(item) {
                        if (item.isFolder) {
                            when (provider) {
                                CloudProvider.BAIDU -> baiduPath = item.path
                                CloudProvider.DRIVE ->
                                    driveStack = driveStack + (item.id to item.name)
                            }
                        } else {
                            viewerIndex = mediaItems.indexOfFirst { it.id == item.id }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudThumb(item: CloudItem, onClick: () -> Unit) {
    Box(
        Modifier
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (item.isFolder) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.Folder, contentDescription = null,
                    tint = Color(0xFFFFD54F), modifier = Modifier.size(40.dp)
                )
                Text(item.name, color = Color.White, fontSize = 11.sp, maxLines = 2)
            }
        } else {
            if (item.thumbUrl != null) {
                AsyncImage(
                    model = item.thumbUrl,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(item.name, color = Color.Gray, fontSize = 11.sp, maxLines = 3)
            }
            if (item.isVideo) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.PlayArrow, contentDescription = null,
                        tint = Color.White, modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CloudViewer(
    provider: CloudProvider,
    items: List<CloudItem>,
    startIndex: Int,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = startIndex) { items.size }
    val current = items.getOrNull(pagerState.currentPage)
    var downloading by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            if (item.isVideo) {
                CloudVideoPage(provider, item, active = page == pagerState.currentPage)
            } else {
                CloudPhotoPage(provider, item)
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
                current?.name ?: "", color = Color.White, fontSize = 14.sp,
                modifier = Modifier.weight(1f)
            )
            if (current != null) {
                IconButton(
                    onClick = {
                        downloading = true
                        scope.launch {
                            val ok = downloadCloudItem(context, provider, current)
                            downloading = false
                            Toast.makeText(
                                context,
                                if (ok) "已下载到手机相册" else "下载失败",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    enabled = !downloading
                ) {
                    if (downloading) {
                        LoadingIndicator(modifier = Modifier.size(22.dp))
                    } else {
                        Icon(
                            Icons.Filled.Download, contentDescription = "下载到手机",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudPhotoPage(provider: CloudProvider, item: CloudItem) {
    val context = LocalContext.current
    var url by remember(item.id) { mutableStateOf<String?>(item.thumbUrl) }
    LaunchedEffect(item.id) {
        url = when (provider) {
            CloudProvider.BAIDU ->
                BaiduClient.downloadLink(context, item.id).getOrNull() ?: item.thumbUrl
            CloudProvider.DRIVE -> item.thumbUrl
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (provider == CloudProvider.DRIVE) {
            AsyncImage(
                model = coil.request.ImageRequest.Builder(context)
                    .data(DriveClient.mediaUrl(item.id))
                    .addHeader(
                        "Authorization",
                        "Bearer ${CloudStore.driveAccessToken(context)}"
                    )
                    .build(),
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun CloudVideoPage(provider: CloudProvider, item: CloudItem, active: Boolean) {
    val context = LocalContext.current
    var playUrl by remember(item.id) { mutableStateOf<String?>(null) }
    var headers by remember(item.id) { mutableStateOf<Map<String, String>>(emptyMap()) }

    LaunchedEffect(item.id) {
        when (provider) {
            CloudProvider.BAIDU -> {
                playUrl = BaiduClient.downloadLink(context, item.id).getOrNull()
                headers = mapOf("User-Agent" to "pan.baidu.com")
            }
            CloudProvider.DRIVE -> {
                playUrl = DriveClient.mediaUrl(item.id)
                headers = DriveClient.authHeaders(context)
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (playUrl != null) {
            VideoPlayer(
                uri = Uri.parse(playUrl),
                modifier = Modifier.fillMaxSize(),
                autoPlay = active,
                headers = headers,
                cacheKey = "cloud-${item.id}-${item.sizeBytes}",
                displayName = item.name
            )
        } else {
            Text("正在获取播放链接…", color = Color.Gray)
        }
    }
}

/** Downloads a cloud item into the device gallery (Pictures/Movies 娜娜相册）. */
suspend fun downloadCloudItem(
    context: android.content.Context,
    provider: CloudProvider,
    item: CloudItem
): Boolean = withContext(Dispatchers.IO) {
    try {
        val url: String
        val headers: Map<String, String>
        when (provider) {
            CloudProvider.BAIDU -> {
                url = BaiduClient.downloadLink(context, item.id).getOrNull() ?: return@withContext false
                headers = mapOf("User-Agent" to "pan.baidu.com")
            }
            CloudProvider.DRIVE -> {
                url = DriveClient.mediaUrl(item.id)
                headers = DriveClient.authHeaders(context)
            }
        }
        val http = OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val reqBuilder = Request.Builder().url(url)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        http.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext false
            val body = resp.body ?: return@withContext false
            val mime = item.mimeType.ifEmpty {
                if (item.isVideo) "video/mp4" else "image/jpeg"
            }
            val collection = if (item.isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        if (item.isVideo) "Movies/娜娜相册" else "Pictures/娜娜相册"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(collection, values)
                ?: return@withContext false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                body.byteStream().copyTo(out)
            } ?: return@withContext false
            if (Build.VERSION.SDK_INT >= 29) {
                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(uri, done, null, null)
            }
            true
        }
    } catch (e: Exception) {
        false
    }
}

/** Copies a local MediaStore item to a temp file for upload. */
fun copyToTempFile(context: android.content.Context, uri: Uri, name: String): File? {
    return try {
        val file = File(context.cacheDir, name)
        context.contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { input.copyTo(it) }
        } ?: return null
        file
    } catch (e: Exception) {
        null
    }
}

/** Backup a local item to the chosen cloud. Returns error message or null on success. */
suspend fun backupToCloud(
    context: android.content.Context,
    provider: CloudProvider,
    item: com.cjy.gallery.data.MediaItem,
    onProgress: (Float) -> Unit = {}
): String? = withContext(Dispatchers.IO) {
    val temp = copyToTempFile(context, item.uri, item.name)
        ?: return@withContext "读取文件失败"
    try {
        when (provider) {
            CloudProvider.BAIDU -> {
                val appDir = "/apps/娜娜相册/backup"
                val r = BaiduClient.uploadFile(context, temp, appDir, onProgress)
                r.exceptionOrNull()?.message
            }
            CloudProvider.DRIVE -> {
                val folder = DriveClient.ensureBackupFolder(context)
                val folderId = folder.getOrNull()
                    ?: return@withContext folder.exceptionOrNull()?.message ?: "创建备份文件夹失败"
                val mime = if (item.isVideo) "video/mp4" else "image/jpeg"
                val r = DriveClient.uploadFile(context, temp, folderId, mime)
                r.exceptionOrNull()?.message
            }
        }
    } finally {
        temp.delete()
    }
}
