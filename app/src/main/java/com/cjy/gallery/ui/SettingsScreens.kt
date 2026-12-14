package com.cjy.gallery.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cjy.gallery.data.DuplicateDetector
import com.cjy.gallery.data.DuplicateGroup
import com.cjy.gallery.data.IndexDb
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.subtitle.AsrModel
import com.cjy.gallery.subtitle.ModelManager
import com.cjy.gallery.subtitle.SubtitleMode
import com.cjy.gallery.subtitle.SubtitleTranslator
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.launch
import java.io.File

object GallerySettings {
    fun prefs(context: android.content.Context) =
        context.getSharedPreferences("gallery_settings", android.content.Context.MODE_PRIVATE)

    fun autoScan(context: android.content.Context): Boolean =
        prefs(context).getBoolean("auto_scan", true)

    fun setAutoScan(context: android.content.Context, v: Boolean) =
        prefs(context).edit().putBoolean("auto_scan", v).apply()

    fun scanDownloads(context: android.content.Context): Boolean =
        prefs(context).getBoolean("scan_downloads", true)

    fun setScanDownloads(context: android.content.Context, v: Boolean) =
        prefs(context).edit().putBoolean("scan_downloads", v).apply()

    fun safTrees(context: android.content.Context): Set<String> =
        prefs(context).getStringSet("saf_trees", emptySet()) ?: emptySet()

    fun addSafTree(context: android.content.Context, uri: String) {
        val set = safTrees(context).toMutableSet()
        set.add(uri)
        prefs(context).edit().putStringSet("saf_trees", set).apply()
    }

    fun removeSafTree(context: android.content.Context, uri: String) {
        val set = safTrees(context).toMutableSet()
        set.remove(uri)
        prefs(context).edit().putStringSet("saf_trees", set).apply()
    }

    fun networkVideos(context: android.content.Context): List<String> =
        (prefs(context).getStringSet("network_videos", emptySet()) ?: emptySet()).toList()

    fun addNetworkVideo(context: android.content.Context, url: String) {
        val set = networkVideos(context).toMutableSet()
        set.add(url)
        prefs(context).edit().putStringSet("network_videos", set).apply()
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.1f KB".format(bytes / 1e3)
    else -> "$bytes B"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onClose: () -> Unit,
    onRescan: () -> Unit,
    onOpenDuplicates: () -> Unit,
    onOpenNetworkVideo: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var autoScan by remember { mutableStateOf(GallerySettings.autoScan(context)) }
    var scanDownloads by remember { mutableStateOf(GallerySettings.scanDownloads(context)) }
    var safTrees by remember { mutableStateOf(GallerySettings.safTrees(context)) }
    var hasAllFiles by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        )
    }
    var networkUrl by remember { mutableStateOf("") }

    val subPrefs = remember {
        context.getSharedPreferences("subtitle_settings", android.content.Context.MODE_PRIVATE)
    }
    var fontSize by remember { mutableFloatStateOf(subPrefs.getFloat("font_size", 18f)) }
    var bgAlpha by remember { mutableFloatStateOf(subPrefs.getFloat("bg_alpha", 0.55f)) }
    var bottomDp by remember { mutableFloatStateOf(subPrefs.getFloat("bottom_dp", 110f)) }
    var mode by remember { mutableStateOf(SubtitleTranslator.subtitleMode(context)) }
    var targetLang by remember { mutableStateOf(SubtitleTranslator.targetLanguage(context)) }

    var selectedModel by remember { mutableStateOf(ModelManager.selectedModel(context)) }
    var downloadingModel by remember { mutableStateOf<AsrModel?>(null) }
    var downloadFraction by remember { mutableFloatStateOf(0f) }
    var modelTick by remember { mutableStateOf(0) }

    val safLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
            }
            GallerySettings.addSafTree(context, uri.toString())
            safTrees = GallerySettings.safTrees(context)
            onRescan()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black, titleContentColor = Color.White,
                    navigationIconContentColor = Color.White
                )
            )
        },
        containerColor = Color.Black
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)
        ) {
            item { SectionTitle("扫描") }
            item {
                SettingSwitch("每次打开自动扫描", "冷启动时自动发现新照片和视频", autoScan) {
                    autoScan = it
                    GallerySettings.setAutoScan(context, it)
                }
            }
            item {
                SettingSwitch(
                    "扫描下载文件夹",
                    "Download、迅雷、百度网盘等目录（三星相册找不到的视频也扫）",
                    scanDownloads
                ) {
                    scanDownloads = it
                    GallerySettings.setScanDownloads(context, it)
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("所有文件访问权限", color = Color.White)
                        Text(
                            if (hasAllFiles) "已开启，可扫描下载目录"
                            else "未开启，下载目录扫描受限",
                            color = Color.Gray, fontSize = 12.sp
                        )
                    }
                    if (!hasAllFiles) {
                        OutlinedButton(onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        }) { Text("去开启") }
                    }
                }
            }
            item {
                OutlinedButton(
                    onClick = { safLauncher.launch(null) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("添加文件夹（手动选目录）") }
            }
            items(safTrees.toList()) { tree ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        Uri.decode(tree).substringAfterLast("/"),
                        color = Color.White, modifier = Modifier.weight(1f), fontSize = 13.sp
                    )
                    TextButton(onClick = {
                        GallerySettings.removeSafTree(context, tree)
                        safTrees = GallerySettings.safTrees(context)
                    }) { Text("移除") }
                }
            }
            item {
                Button(onClick = onRescan, modifier = Modifier.fillMaxWidth()) {
                    Text("重新扫描")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenDuplicates, modifier = Modifier.fillMaxWidth()) {
                    Text("重复项检测")
                }
            }

            item { SectionTitle("网络视频") }
            item {
                androidx.compose.material3.OutlinedTextField(
                    value = networkUrl,
                    onValueChange = { networkUrl = it },
                    label = { Text("粘贴 m3u8 / mp4 链接") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val url = networkUrl.trim()
                        if (url.startsWith("http")) {
                            GallerySettings.addNetworkVideo(context, url)
                            onOpenNetworkVideo(url)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("播放网络视频") }
                Spacer(Modifier.height(8.dp))
            }
            items(GallerySettings.networkVideos(context)) { url ->
                Text(
                    url,
                    color = Color(0xFF8AB4F8),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenNetworkVideo(url) }
                        .padding(vertical = 4.dp)
                )
            }

            item { SectionTitle("字幕模型") }
            items(AsrModel.entries) { model ->
                val downloaded = ModelManager.isDownloaded(context, model)
                val isSelected = selectedModel == model
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1C1E)),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(model.label, color = Color.White)
                                Text(
                                    "${model.sizeLabel} · ${if (downloaded) "已下载" else "未下载"}",
                                    color = Color.Gray, fontSize = 12.sp
                                )
                            }
                            if (isSelected) {
                                Text("使用中", color = Color(0xFF8AB4F8), fontSize = 13.sp)
                            }
                        }
                        if (downloadingModel == model) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { downloadFraction },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Row {
                                if (!downloaded) {
                                    TextButton(onClick = {
                                        downloadingModel = model
                                        downloadFraction = 0f
                                        scope.launch {
                                            ModelManager.download(context, model) {
                                                downloadFraction = it
                                            }
                                            downloadingModel = null
                                            modelTick++
                                        }
                                    }) { Text("下载") }
                                } else {
                                    if (!isSelected) {
                                        TextButton(onClick = {
                                            ModelManager.selectModel(context, model)
                                            selectedModel = model
                                        }) { Text("设为默认") }
                                    }
                                    TextButton(onClick = {
                                        ModelManager.delete(context, model)
                                        modelTick++
                                    }) { Text("删除") }
                                }
                            }
                        }
                    }
                }
            }

            item { SectionTitle("字幕显示") }
            item {
                Text("显示模式", color = Color.White)
                Row {
                    listOf(
                        SubtitleMode.ORIGINAL to "原文",
                        SubtitleMode.CHINESE to "中文",
                        SubtitleMode.BILINGUAL to "双语"
                    ).forEach { (m, label) ->
                        androidx.compose.material3.FilterChip(
                            selected = mode == m,
                            onClick = {
                                mode = m
                                SubtitleTranslator.setSubtitleMode(context, m)
                            },
                            label = { Text(label) },
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("翻译目标语言", color = Color.White)
                Row {
                    listOf(
                        TranslateLanguage.CHINESE to "简体中文",
                        TranslateLanguage.ENGLISH to "English",
                        TranslateLanguage.JAPANESE to "日本語",
                        TranslateLanguage.KOREAN to "한국어"
                    ).forEach { (lang, label) ->
                        androidx.compose.material3.FilterChip(
                            selected = targetLang == lang,
                            onClick = {
                                targetLang = lang
                                SubtitleTranslator.setTargetLanguage(context, lang)
                            },
                            label = { Text(label) },
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("字号 ${fontSize.toInt()}sp", color = Color.White)
                Slider(
                    value = fontSize,
                    onValueChange = {
                        fontSize = it
                        subPrefs.edit().putFloat("font_size", it).apply()
                    },
                    valueRange = 12f..32f
                )
                Text("背景不透明度", color = Color.White)
                Slider(
                    value = bgAlpha,
                    onValueChange = {
                        bgAlpha = it
                        subPrefs.edit().putFloat("bg_alpha", it).apply()
                    },
                    valueRange = 0f..1f
                )
                Text("字幕位置（距底部）", color = Color.White)
                Slider(
                    value = bottomDp,
                    onValueChange = {
                        bottomDp = it
                        subPrefs.edit().putFloat("bottom_dp", it).apply()
                    },
                    valueRange = 40f..300f
                )
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = Color(0xFF8AB4F8),
        fontSize = 15.sp,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)
    )
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White)
            Text(subtitle, color = Color.Gray, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesScreen(
    items: List<MediaItem>,
    onClose: () -> Unit,
    onTrashItems: (List<MediaItem>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var groups by remember { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf("") }
    var fraction by remember { mutableFloatStateOf(0f) }
    var keepOverrides by remember { mutableStateOf<Map<Int, Long>>(emptyMap()) }
    var mergedGroups by remember { mutableStateOf<Set<Int>>(emptySet()) }

    fun runDetection() {
        running = true
        scope.launch {
            val index = IndexDb(context)
            groups = DuplicateDetector.detect(context, items, index) { s, f ->
                stage = s
                fraction = f
            }
            running = false
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { runDetection() }

    val totalReclaimable = groups.withIndex()
        .filter { it.index !in mergedGroups }
        .sumOf { (idx, g) ->
            val keepId = keepOverrides[idx] ?: g.recommendedKeepId
            g.items.filter { it.id != keepId }.sumOf { it.size }
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("重复项") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { runDetection() }) { Text("重新检测") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black, titleContentColor = Color.White,
                    navigationIconContentColor = Color.White
                )
            )
        },
        containerColor = Color.Black
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (running) {
                Column(Modifier.padding(16.dp)) {
                    Text(stage, color = Color.White)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else if (groups.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("没有发现重复项", color = Color.Gray)
                }
            } else {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1C1E)),
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "共 ${groups.size} 组重复，可释放 ${formatBytes(totalReclaimable)}",
                            color = Color.White
                        )
                        Text(
                            "合并会保留推荐的一份，其余移入回收站（可恢复）",
                            color = Color.Gray, fontSize = 12.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val toTrash = mutableListOf<MediaItem>()
                                groups.withIndex()
                                    .filter { it.index !in mergedGroups }
                                    .forEach { (idx, g) ->
                                        val keepId = keepOverrides[idx] ?: g.recommendedKeepId
                                        toTrash += g.items.filter { it.id != keepId }
                                    }
                                onTrashItems(toTrash)
                                mergedGroups = groups.indices.toSet()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("全部合并") }
                    }
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(groups.withIndex().toList()) { (idx, group) ->
                        if (idx in mergedGroups) return@items
                        val keepId = keepOverrides[idx] ?: group.recommendedKeepId
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = Color(0xFF1C1C1E)
                            ),
                            modifier = Modifier.fillMaxWidth().padding(
                                horizontal = 16.dp, vertical = 4.dp
                            )
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    "${group.items.size} 个 · 可释放 ${formatBytes(group.items.filter { it.id != keepId }.sumOf { it.size })}",
                                    color = Color.White, fontSize = 13.sp
                                )
                                Text(
                                    when (group.kind) {
                                        "exact" -> "完全相同"
                                        "similar-image" -> "相似图片"
                                        else -> "相似视频"
                                    },
                                    color = Color.Gray, fontSize = 11.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Row {
                                    group.items.take(4).forEach { item ->
                                        Column(
                                            Modifier
                                                .weight(1f)
                                                .padding(end = 6.dp)
                                                .clickable {
                                                    keepOverrides =
                                                        keepOverrides + (idx to item.id)
                                                }
                                        ) {
                                            Box {
                                                AsyncImage(
                                                    model = item.uri,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(90.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(Color.DarkGray)
                                                )
                                                if (item.id == keepId) {
                                                    Text(
                                                        "保留",
                                                        color = Color.White,
                                                        fontSize = 11.sp,
                                                        modifier = Modifier
                                                            .align(Alignment.TopStart)
                                                            .background(Color(0xFF2E7D32))
                                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                "${item.width}×${item.height}",
                                                color = Color.Gray, fontSize = 10.sp
                                            )
                                            Text(
                                                formatBytes(item.size),
                                                color = Color.Gray, fontSize = 10.sp
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "点缩略图可改保留哪张",
                                    color = Color.Gray, fontSize = 11.sp
                                )
                                Button(
                                    onClick = {
                                        onTrashItems(
                                            group.items.filter { it.id != keepId }
                                        )
                                        mergedGroups = mergedGroups + idx
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("合并这一组") }
                            }
                        }
                    }
                }
            }
        }
    }
}
