package com.nocturne.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nocturne.app.data.Library
import com.nocturne.app.player.AudioFx
import com.nocturne.app.player.Downloads
import com.nocturne.app.player.MediaSources
import com.nocturne.app.player.PlaybackService
import dev.chrisbanes.haze.HazeState

@Composable
fun SettingsScreen(
    hazeState: HazeState,
    onBack: () -> Unit,
    onAccentChanged: (String) -> Unit,
    onFontChanged: (String) -> Unit = {},
    onLyricsFontChanged: (String) -> Unit = {},
    bottomPadding: Dp
) {
    val context = LocalContext.current
    var audioQuality by remember { mutableStateOf(Library.audioQuality) }
    var downloadQuality by remember { mutableStateOf(Library.downloadQuality) }
    var accent by remember { mutableStateOf(Library.accentName) }
    var font by remember { mutableStateOf(Library.fontName) }
    var lyricsFont by remember { mutableStateOf(Library.lyricsFontName) }
    var autoplay by remember { mutableStateOf(Library.autoplayRadio) }
    var crossfade by remember { mutableIntStateOf(Library.crossfadeSec) }
    var skipSilence by remember { mutableStateOf(Library.skipSilence) }
    var wifiOnly by remember { mutableStateOf(Library.wifiOnlyDownloads) }
    var cacheSizeMb by remember { mutableStateOf(Library.cacheSizeMb) }
    var downloadLimitMb by remember { mutableStateOf(Library.downloadLimitMb) }
    var showCustomDownloadLimit by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf(Library.downloadFolderName) }
    var cacheBytes by remember { mutableStateOf(MediaSources.streamCacheSize(context)) }
    var downloadBytes by remember { mutableStateOf(Downloads.totalDownloadedBytes(context)) }
    // Sizes update instantly when a download finishes/removes or the
    // cache changes — never stale until restart.
    val downloadStates by Downloads.states.collectAsState()
    LaunchedEffect(downloadStates) {
        downloadBytes = Downloads.totalDownloadedBytes(context)
        cacheBytes = MediaSources.streamCacheSize(context)
    }
    // Cache grows while songs play/prefetch: keep both sizes live.
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(2000)
            downloadBytes = Downloads.totalDownloadedBytes(context)
            cacheBytes = MediaSources.streamCacheSize(context)
        }
    }
    var message by remember { mutableStateOf<String?>(null) }
    var showCustomCache by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }
    var confirmDeleteDownloads by remember { mutableStateOf(false) }
    // null = settings menu; otherwise the open settings page.
    var page by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = page != null) { page = null }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) { /* permission may already be held */ }
            val name = uri.lastPathSegment?.substringAfterLast(':')
                ?.substringAfterLast('/') ?: "Chosen folder"
            Library.updateDownloadFolder(uri.toString(), name)
            folderName = name
            message = "Downloads will save to $name"
        }
    }

    val fontPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val dir = java.io.File(context.filesDir, "fonts").apply { mkdirs() }
                val dest = java.io.File(dir, "custom-font")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                }
                if (dest.length() > 0) {
                    font = "custom"
                    Library.updateFont("custom")
                    onFontChanged("custom")
                    message = "Custom font applied"
                }
            } catch (e: Exception) {
                message = "Could not load that font file"
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 48.dp, bottom = bottomPadding)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(42.dp).glass(hazeState, CircleShape)
                        .clickable { if (page != null) page = null else onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back",
                        tint = Color.White, modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(16.dp))
                Text(
                    when (page) {
                        "playback" -> "Playback Settings"
                        "download" -> "Download Settings"
                        "accent" -> "UI Accent"
                        "about" -> "About"
                        else -> "Settings"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = NocturneColors.TextPrimary
                )
            }
            Spacer(Modifier.height(20.dp))
        }

        item {
            if (page == null) {
                SettingsMenuRow(
                    hazeState, Icons.Filled.PlayArrow, "Playback Settings",
                    "Song quality, autoplay, crossfade"
                ) { page = "playback" }
                SettingsMenuRow(
                    hazeState, Icons.Filled.Download, "Download Settings",
                    "Download quality, folder, cache size"
                ) { page = "download" }
                SettingsMenuRow(
                    hazeState, Icons.Filled.Palette, "UI Accent",
                    "Accent colour of the app"
                ) { page = "accent" }
                SettingsMenuRow(
                    hazeState, Icons.Filled.Info, "About",
                    "Version and about GlassTune"
                ) { page = "about" }
                Spacer(Modifier.height(24.dp))
            }
            if (page == "playback") {
            // ---------- Playback Settings ----------
            SettingsSection(hazeState, "Playback") {
                Text(
                    "Song quality",
                    style = MaterialTheme.typography.bodyLarge,
                    color = NocturneColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                QualityPicker(audioQuality) {
                    audioQuality = it
                    Library.updateAudioQuality(it)
                }
                Text(
                    "Best is up to 160 kbps Opus. Changes apply to the next song.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextTertiary,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Spacer(Modifier.height(20.dp))
                ToggleRow(
                    "Autoplay",
                    "Keep playing similar songs when the queue ends",
                    autoplay
                ) {
                    autoplay = it
                    Library.updateAutoplayRadio(it)
                }
                Spacer(Modifier.height(18.dp))
                ToggleRow(
                    "Skip silence",
                    "Skip silent parts inside songs automatically",
                    skipSilence
                ) {
                    skipSilence = it
                    Library.updateSkipSilence(it)
                    PlaybackService.instance?.setSkipSilence(it)
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    "Crossfade: ${if (crossfade == 0) "Off" else "$crossfade sec"}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = NocturneColors.TextPrimary
                )
                Slider(
                    value = crossfade.toFloat(),
                    onValueChange = { crossfade = it.toInt() },
                    onValueChangeFinished = { Library.updateCrossfade(crossfade) },
                    valueRange = 0f..12f,
                    steps = 11,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = LocalAccent.current,
                        inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                    )
                )
            }

            }
            if (page == "download") {
            // ---------- Download Settings ----------
            SettingsSection(hazeState, "Downloads") {
                Text(
                    "Download quality",
                    style = MaterialTheme.typography.bodyLarge,
                    color = NocturneColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                QualityPicker(downloadQuality) {
                    downloadQuality = it
                    Library.updateDownloadQuality(it)
                }
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Download folder",
                            style = MaterialTheme.typography.bodyLarge,
                            color = NocturneColors.TextPrimary
                        )
                        Text(
                            folderName ?: "Music/GlassTune (default)",
                            style = MaterialTheme.typography.bodySmall,
                            color = NocturneColors.TextSecondary
                        )
                    }
                    GlassPillButton(text = "Change", filled = false, onClick = {
                        folderPicker.launch(null)
                    })
                }
                if (folderName != null) {
                    Text(
                        "Reset to Music/GlassTune",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAccent.current,
                        modifier = Modifier.clickable {
                            Library.updateDownloadFolder(null, null)
                            folderName = null
                            message = "Downloads will save to Music/GlassTune"
                        }.padding(top = 8.dp)
                    )
                }
                Text(
                    "Downloaded songs are saved there as audio files. " +
                        "SoundCloud downloads stay inside the app for offline play.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextTertiary,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Spacer(Modifier.height(18.dp))
                ToggleRow(
                    "Download on Wi-Fi only",
                    "Pause downloads on mobile data",
                    wifiOnly
                ) {
                    wifiOnly = it
                    Library.updateWifiOnlyDownloads(it)
                    Downloads.applyRequirements(context)
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    "Song cache size",
                    style = MaterialTheme.typography.bodyLarge,
                    color = NocturneColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                var cacheMenu by remember { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, glassBorderBrush(0.25f), RoundedCornerShape(14.dp))
                            .clickable { cacheMenu = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            when {
                                cacheSizeMb < 0 -> "No limit"
                                cacheSizeMb == 100L -> "100 MB"
                                cacheSizeMb == 1024L -> "1 GB"
                                else -> "$cacheSizeMb MB (custom)"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = NocturneColors.TextPrimary
                        )
                        Text("▾", color = NocturneColors.TextSecondary)
                    }
                    DropdownMenu(
                        expanded = cacheMenu,
                        onDismissRequest = { cacheMenu = false },
                        containerColor = Color(0xFF1A211C)
                    ) {
                        DropdownMenuItem(
                            text = { Text("100 MB", color = NocturneColors.TextPrimary) },
                            onClick = {
                                cacheMenu = false
                                cacheSizeMb = 100; Library.updateCacheSizeMb(100)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("1 GB", color = NocturneColors.TextPrimary) },
                            onClick = {
                                cacheMenu = false
                                cacheSizeMb = 1024; Library.updateCacheSizeMb(1024)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Custom", color = NocturneColors.TextPrimary) },
                            onClick = {
                                cacheMenu = false
                                showCustomCache = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("No limit", color = NocturneColors.TextPrimary) },
                            onClick = {
                                cacheMenu = false
                                cacheSizeMb = -1; Library.updateCacheSizeMb(-1)
                            }
                        )
                    }
                }
                Text(
                    "New cache size applies after restarting the app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextTertiary,
                    modifier = Modifier.padding(top = 8.dp)
                )

                Spacer(Modifier.height(18.dp))
                Text(
                    "Download size limit",
                    style = MaterialTheme.typography.bodyLarge,
                    color = NocturneColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                var limitMenu by remember { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, glassBorderBrush(0.25f), RoundedCornerShape(14.dp))
                            .clickable { limitMenu = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            when {
                                downloadLimitMb < 0 -> "No limit"
                                downloadLimitMb == 100L -> "100 MB"
                                downloadLimitMb == 1024L -> "1 GB"
                                else -> "$downloadLimitMb MB (custom)"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = NocturneColors.TextPrimary
                        )
                        Text("▾", color = NocturneColors.TextSecondary)
                    }
                    DropdownMenu(
                        expanded = limitMenu,
                        onDismissRequest = { limitMenu = false },
                        containerColor = Color(0xFF1A211C)
                    ) {
                        DropdownMenuItem(
                            text = { Text("100 MB", color = NocturneColors.TextPrimary) },
                            onClick = {
                                limitMenu = false
                                downloadLimitMb = 100
                                Library.updateDownloadLimitMb(100)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("1 GB", color = NocturneColors.TextPrimary) },
                            onClick = {
                                limitMenu = false
                                downloadLimitMb = 1024
                                Library.updateDownloadLimitMb(1024)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Custom", color = NocturneColors.TextPrimary) },
                            onClick = {
                                limitMenu = false
                                showCustomDownloadLimit = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("No limit", color = NocturneColors.TextPrimary) },
                            onClick = {
                                limitMenu = false
                                downloadLimitMb = -1
                                Library.updateDownloadLimitMb(-1)
                            }
                        )
                    }
                }
                Text(
                    "When the limit is reached, new downloads are blocked " +
                        "with a message.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextTertiary,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Song cache",
                            style = MaterialTheme.typography.bodyLarge,
                            color = NocturneColors.TextPrimary
                        )
                        Text(
                            formatBytes(cacheBytes),
                            style = MaterialTheme.typography.bodySmall,
                            color = NocturneColors.TextSecondary
                        )
                    }
                    GlassPillButton(text = "Clear cache", filled = false, onClick = {
                        confirmClearCache = true
                    })
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Downloads",
                            style = MaterialTheme.typography.bodyLarge,
                            color = NocturneColors.TextPrimary
                        )
                        Text(
                            formatBytes(downloadBytes),
                            style = MaterialTheme.typography.bodySmall,
                            color = NocturneColors.TextSecondary
                        )
                    }
                    GlassPillButton(
                        text = "Clear all downloads", filled = false,
                        onClick = { confirmDeleteDownloads = true }
                    )
                }
                if (message != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        message!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAccent.current
                    )
                }
            }

            }
            if (page == "accent") {
            // ---------- UI Accent ----------
            SettingsSection(hazeState, "Accent colour") {
                NocturneColors.accents.entries.chunked(4).forEach { rowAccents ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    rowAccents.forEach { (name, color) ->
                        Box(
                            Modifier.size(46.dp).clip(CircleShape)
                                .background(color)
                                .border(
                                    width = if (accent == name) 2.dp else 1.dp,
                                    brush = if (accent == name)
                                        androidx.compose.ui.graphics.SolidColor(Color.White)
                                    else glassBorderBrush(0.3f),
                                    shape = CircleShape
                                )
                                .clickable {
                                    accent = name
                                    Library.updateAccent(name)
                                    onAccentChanged(name)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (accent == name) {
                                Icon(
                                    Icons.Filled.CheckCircle, contentDescription = name,
                                    tint = Color.White, modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                }
            }

            SettingsSection(hazeState, "Colour creator") {
                UniversalColourPicker(
                    initial = NocturneColors.accent(accent)
                ) { picked ->
                    val hex = String.format(
                        "#%02X%02X%02X",
                        (picked.red * 255).toInt(),
                        (picked.green * 255).toInt(),
                        (picked.blue * 255).toInt()
                    )
                    val value = "custom:$hex"
                    accent = value
                    Library.updateAccent(value)
                    onAccentChanged(value)
                }
            }
            SettingsSection(hazeState, "Fonts") {
                Text(
                    "App font",
                    style = MaterialTheme.typography.bodyLarge,
                    color = NocturneColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                FontDropdown(
                    selected = font,
                    options = listOf(
                        "default" to "Default",
                        "poppins" to "Poppins",
                        "inter" to "Inter",
                        "montserrat" to "Montserrat",
                        "nunito" to "Nunito",
                        "quicksand" to "Quicksand",
                        "raleway" to "Raleway",
                        "outfit" to "Outfit",
                        "manrope" to "Manrope",
                        "dmsans" to "DM Sans",
                        "custom" to "Custom font file…"
                    ),
                    context = context
                ) { value ->
                    if (value == "custom") {
                        fontPicker.launch(arrayOf("*/*"))
                    } else {
                        font = value
                        Library.updateFont(value)
                        onFontChanged(value)
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    "Lyrics font",
                    style = MaterialTheme.typography.bodyLarge,
                    color = NocturneColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                FontDropdown(
                    selected = lyricsFont,
                    options = listOf(
                        "default" to "Same as app font",
                        "poppins" to "Poppins",
                        "inter" to "Inter",
                        "montserrat" to "Montserrat",
                        "nunito" to "Nunito",
                        "quicksand" to "Quicksand",
                        "raleway" to "Raleway",
                        "playfair" to "Playfair Display",
                        "lora" to "Lora",
                        "outfit" to "Outfit",
                        "manrope" to "Manrope",
                        "dmsans" to "DM Sans"
                    ),
                    context = context
                ) { value ->
                    lyricsFont = value
                    Library.updateLyricsFont(value)
                    onLyricsFontChanged(value)
                }
                if (message != null && page == "accent") {
                    Text(
                        message!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAccent.current,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            }
            }
            if (page == "about") {
            // ---------- About ----------
            SettingsSection(hazeState, "GlassTune") {
                val version = remember {
                    try {
                        context.packageManager
                            .getPackageInfo(context.packageName, 0).versionName
                    } catch (e: Exception) { "" }
                }
                Text(
                    "GlassTune $version",
                    style = MaterialTheme.typography.titleMedium,
                    color = NocturneColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Developer: Suryaxcristiano",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NocturneColors.TextSecondary
                )
                Spacer(Modifier.height(14.dp))
                listOf(
                    "Telegram" to "https://t.me/suryaxcristiano",
                    "GitHub" to "https://github.com/suryaxcristiano7",
                    "GlassTune on GitHub" to
                        "https://github.com/suryaxcristiano7/GlassTune"
                ).forEach { (label, url) ->
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NocturneColors.Accent,
                        modifier = Modifier
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            android.net.Uri.parse(url)
                                        )
                                    )
                                }
                            }
                            .padding(vertical = 6.dp)
                    )
                }
            }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showCustomCache) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCustomCache = false },
            containerColor = Color(0xFF141A16),
            title = { Text("Custom cache size", color = NocturneColors.TextPrimary) },
            text = {
                Column {
                    Text(
                        "Size in MB (50 to 51200)",
                        style = MaterialTheme.typography.bodySmall,
                        color = NocturneColors.TextSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.filter { c -> c.isDigit() } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { Text("e.g. 500") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val mb = text.toLongOrNull()?.coerceIn(50, 51200)
                    if (mb != null) {
                        cacheSizeMb = mb
                        Library.updateCacheSizeMb(mb)
                    }
                    showCustomCache = false
                }) { Text("Set", color = LocalAccent.current) }
            },
            dismissButton = {
                TextButton(onClick = { showCustomCache = false }) {
                    Text("Cancel", color = NocturneColors.TextSecondary)
                }
            }
        )
    }

    if (showCustomDownloadLimit) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCustomDownloadLimit = false },
            containerColor = Color(0xFF141A16),
            title = { Text("Custom download limit", color = NocturneColors.TextPrimary) },
            text = {
                Column {
                    Text(
                        "Size in MB (50 to 51200)",
                        style = MaterialTheme.typography.bodySmall,
                        color = NocturneColors.TextSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.filter { c -> c.isDigit() } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { Text("e.g. 500") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val mb = text.toLongOrNull()?.coerceIn(50, 51200)
                    if (mb != null) {
                        downloadLimitMb = mb
                        Library.updateDownloadLimitMb(mb)
                    }
                    showCustomDownloadLimit = false
                }) { Text("Set", color = LocalAccent.current) }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDownloadLimit = false }) {
                    Text("Cancel", color = NocturneColors.TextSecondary)
                }
            }
        )
    }
    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            containerColor = Color(0xFF141A16),
            title = { Text("Clear song cache?", color = NocturneColors.TextPrimary) },
            text = {
                Text(
                    "Cached songs (${formatBytes(cacheBytes)}) will be removed. " +
                        "Downloads and playlists stay.",
                    color = NocturneColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    MediaSources.clearStreamCache(context)
                    cacheBytes = MediaSources.streamCacheSize(context)
                    message = "Song cache cleared"
                    confirmClearCache = false
                }) { Text("Clear", color = Color(0xFFFF6B6B)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) {
                    Text("Cancel", color = NocturneColors.TextSecondary)
                }
            }
        )
    }
    if (confirmDeleteDownloads) {
        AlertDialog(
            onDismissRequest = { confirmDeleteDownloads = false },
            containerColor = Color(0xFF141A16),
            title = { Text("Delete all downloads?", color = NocturneColors.TextPrimary) },
            text = {
                Text(
                    "All downloaded songs (${formatBytes(downloadBytes)}) will be " +
                        "removed from the app. Files already saved in your " +
                        "download folder stay there.",
                    color = NocturneColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Downloads.removeAll(context)
                    downloadBytes = 0
                    message = "All downloads deleted"
                    confirmDeleteDownloads = false
                }) { Text("Delete", color = Color(0xFFFF6B6B)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteDownloads = false }) {
                    Text("Cancel", color = NocturneColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun FontDropdown(
    selected: String,
    options: List<Pair<String, String>>,
    context: android.content.Context,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == selected }?.second
        ?: if (selected == "custom") "Custom font" else "Default"
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, glassBorderBrush(0.25f), RoundedCornerShape(14.dp))
                .clickable { expanded = true }
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                selectedLabel,
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = fontFamilyFor(selected, context),
                color = NocturneColors.TextPrimary
            )
            Text("\u25be", color = NocturneColors.TextSecondary)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = Color(0xFF1A211C)
        ) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = {
                        Text(
                            label,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = fontFamilyFor(value, context),
                            color = NocturneColors.TextPrimary,
                            modifier = Modifier.padding(vertical = 6.dp)
                        )
                    },
                    trailingIcon = if (value == selected) {
                        {
                            Icon(
                                Icons.Filled.CheckCircle, contentDescription = "Selected",
                                tint = LocalAccent.current, modifier = Modifier.size(20.dp)
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(value)
                    }
                )
            }
        }
    }
}


@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = NocturneColors.TextPrimary
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = NocturneColors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = LocalAccent.current
            )
        )
    }
}

@Composable
private fun SettingsMenuRow(
    hazeState: HazeState,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
            .glass(hazeState, RoundedCornerShape(20.dp))
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(LocalAccent.current.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon, contentDescription = null,
                tint = LocalAccent.current, modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = NocturneColors.TextPrimary
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = NocturneColors.TextSecondary
            )
        }
        Text("›", color = NocturneColors.TextSecondary)
    }
}

@Composable
private fun SettingsSection(
    hazeState: HazeState,
    title: String,
    content: @Composable () -> Unit
) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(
            title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = LocalAccent.current,
            modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
        )
        Box(
            Modifier.fillMaxWidth().glass(hazeState, RoundedCornerShape(22.dp))
                .padding(18.dp)
        ) {
            Column { content() }
        }
    }
}

@Composable
private fun QualityPicker(selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("low" to "Low", "medium" to "Medium", "best" to "Best").forEach { (value, label) ->
            val isSel = selected == value
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(
                        if (isSel) LocalAccent.current else Color.White.copy(alpha = 0.08f)
                    )
                    .border(1.dp, glassBorderBrush(0.25f), RoundedCornerShape(50))
                    .clickable { onSelect(value) }
                    .padding(horizontal = 18.dp, vertical = 9.dp)
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isSel) Color.White else NocturneColors.TextPrimary
                )
            }
        }
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
}

@Composable
fun AudioLabScreen(
    hazeState: HazeState,
    onBack: () -> Unit,
    bottomPadding: Dp
) {
    val eq = remember { PlaybackService.instance?.equalizer() }
    var presetName by remember { mutableStateOf(Library.fxPreset) }
    var key by remember { mutableFloatStateOf(Library.fxKeySemitones) }
    var tempo by remember { mutableFloatStateOf(Library.fxTempo) }
    var bass by remember { mutableFloatStateOf(Library.fxBass.toFloat()) }
    var virt by remember { mutableFloatStateOf(Library.fxVirtualizer.toFloat()) }
    var loud by remember { mutableFloatStateOf(Library.fxLoudnessMb.toFloat()) }
    var reverb by remember { mutableIntStateOf(Library.fxReverb) }
    var reverbAmount by remember {
        mutableFloatStateOf(Library.fxReverbAmount.toFloat())
    }
    var eqEnabled by remember { mutableStateOf(Library.fxEqEnabled) }
    val bandLevels = remember {
        val bands = eq?.numberOfBands ?: 5
        (0 until bands).map {
            mutableFloatStateOf(
                Library.fxEqBands.getOrElse(it) { 0 }.toFloat()
            )
        }.toMutableList()
    }

    fun refreshFromLibrary() {
        presetName = Library.fxPreset
        key = Library.fxKeySemitones
        tempo = Library.fxTempo
        bass = Library.fxBass.toFloat()
        virt = Library.fxVirtualizer.toFloat()
        loud = Library.fxLoudnessMb.toFloat()
        reverb = Library.fxReverb
        reverbAmount = Library.fxReverbAmount.toFloat()
        eqEnabled = Library.fxEqEnabled
        for (i in bandLevels.indices) {
            bandLevels[i].floatValue =
                Library.fxEqBands.getOrElse(i) { 0 }.toFloat()
        }
    }

    @Composable
    fun FxSlider(
        label: String,
        valueText: String,
        value: Float,
        range: ClosedFloatingPointRange<Float>,
        steps: Int = 0,
        onChange: (Float) -> Unit
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = NocturneColors.TextPrimary,
                modifier = Modifier.width(104.dp)
            )
            Slider(
                value = value,
                onValueChange = onChange,
                valueRange = range,
                steps = steps,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = LocalAccent.current,
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                ),
                modifier = Modifier.weight(1f)
            )
            Text(
                valueText,
                style = MaterialTheme.typography.bodySmall,
                color = NocturneColors.TextSecondary,
                modifier = Modifier.width(64.dp)
            )
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 48.dp, bottom = bottomPadding)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(42.dp).glass(hazeState, CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White, modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Audio Lab",
                        style = MaterialTheme.typography.titleLarge,
                        color = NocturneColors.TextPrimary
                    )
                    Text(
                        "Equalizer & professional effects",
                        style = MaterialTheme.typography.bodySmall,
                        color = NocturneColors.TextSecondary
                    )
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, glassBorderBrush(0.3f), RoundedCornerShape(50))
                        .clickable {
                            AudioFx.reset()
                            refreshFromLibrary()
                        }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Text(
                        "Reset",
                        style = MaterialTheme.typography.labelMedium,
                        color = NocturneColors.TextPrimary
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        item {
            SettingsSection(hazeState, "Presets") {
                AudioFx.presets.chunked(3).forEach { rowPresets ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowPresets.forEach { preset ->
                            val selected = presetName == preset.name
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(
                                        if (selected) LocalAccent.current
                                        else Color.White.copy(alpha = 0.08f)
                                    )
                                    .border(
                                        1.dp, glassBorderBrush(0.25f),
                                        RoundedCornerShape(50)
                                    )
                                    .clickable {
                                        AudioFx.applyPreset(preset)
                                        refreshFromLibrary()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 9.dp)
                            ) {
                                Text(
                                    preset.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) Color.White
                                    else NocturneColors.TextPrimary
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Text(
                    "Lofi, Slowed + Reverb, Nightcore and more — one tap, " +
                        "then fine-tune below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextTertiary
                )
            }
        }

        item {
            SettingsSection(hazeState, "Key & tempo") {
                FxSlider(
                    label = "Key",
                    valueText = "%+.0f st".format(key),
                    value = key, range = -12f..12f, steps = 23
                ) { v ->
                    key = v
                    Library.fxKeySemitones = v
                    AudioFx.changed()
                    presetName = Library.fxPreset
                }
                FxSlider(
                    label = "Tempo",
                    valueText = "%.2fx".format(tempo),
                    value = tempo, range = 0.5f..2f
                ) { v ->
                    tempo = v
                    Library.fxTempo = v
                    AudioFx.changed()
                    presetName = Library.fxPreset
                }
                Text(
                    "Key shifts pitch in semitones without changing speed. " +
                        "Tempo changes BPM without changing pitch.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextTertiary
                )
            }
        }

        item {
            SettingsSection(hazeState, "Equalizer") {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Enabled",
                        style = MaterialTheme.typography.bodyLarge,
                        color = NocturneColors.TextPrimary
                    )
                    Switch(
                        checked = eqEnabled,
                        onCheckedChange = {
                            eqEnabled = it
                            Library.fxEqEnabled = it
                            AudioFx.changed()
                            presetName = Library.fxPreset
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LocalAccent.current
                        )
                    )
                }
                if (eq == null) {
                    Text(
                        "Start playing a song to use the equalizer bands.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NocturneColors.TextTertiary,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                } else {
                    val range = eq.bandLevelRange
                    for (band in 0 until eq.numberOfBands) {
                        val freqHz = eq.getCenterFreq(band.toShort()) / 1000
                        val freqLabel = if (freqHz >= 1000)
                            "${freqHz / 1000} kHz" else "$freqHz Hz"
                        FxSlider(
                            label = freqLabel,
                            valueText = "%+.0f dB".format(
                                bandLevels[band].floatValue / 100f
                            ),
                            value = bandLevels[band].floatValue,
                            range = range[0].toFloat()..range[1].toFloat()
                        ) { v ->
                            bandLevels[band].floatValue = v
                            Library.fxEqEnabled = true
                            eqEnabled = true
                            Library.fxEqBands = bandLevels.map {
                                it.floatValue.toInt()
                            }
                            AudioFx.changed()
                            presetName = Library.fxPreset
                        }
                    }
                }
            }
        }

        item {
            SettingsSection(hazeState, "Effects") {
                FxSlider(
                    label = "Bass boost",
                    valueText = "${(bass / 10).toInt()}%",
                    value = bass, range = 0f..1000f
                ) { v ->
                    bass = v
                    Library.fxBass = v.toInt()
                    AudioFx.changed()
                    presetName = Library.fxPreset
                }
                FxSlider(
                    label = "Surround",
                    valueText = "${(virt / 10).toInt()}%",
                    value = virt, range = 0f..1000f
                ) { v ->
                    virt = v
                    Library.fxVirtualizer = v.toInt()
                    AudioFx.changed()
                    presetName = Library.fxPreset
                }
                FxSlider(
                    label = "Loudness",
                    valueText = "%+.0f dB".format(loud / 100f),
                    value = loud, range = -1500f..1500f
                ) { v ->
                    loud = v
                    Library.fxLoudnessMb = v.toInt()
                    AudioFx.changed()
                    presetName = Library.fxPreset
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Reverb",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NocturneColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                val reverbNames = listOf(
                    "Off", "Small room", "Medium room", "Large room",
                    "Medium hall", "Large hall", "Plate"
                )
                reverbNames.chunked(3).forEach { rowNames ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowNames.forEach { name ->
                            val idx = reverbNames.indexOf(name) - 1
                            val selected = reverb == idx
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(
                                        if (selected) LocalAccent.current
                                        else Color.White.copy(alpha = 0.08f)
                                    )
                                    .border(
                                        1.dp, glassBorderBrush(0.25f),
                                        RoundedCornerShape(50)
                                    )
                                    .clickable {
                                        reverb = idx
                                        Library.fxReverb = idx
                                        AudioFx.changed()
                                        presetName = Library.fxPreset
                                    }
                                    .padding(horizontal = 14.dp, vertical = 9.dp)
                            ) {
                                Text(
                                    name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) Color.White
                                    else NocturneColors.TextPrimary
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                FxSlider(
                    label = "Reverb amount",
                    valueText = "${reverbAmount.toInt()}%",
                    value = reverbAmount, range = 0f..100f
                ) { v ->
                    reverbAmount = v
                    Library.fxReverbAmount = v.toInt()
                    AudioFx.changed()
                    presetName = Library.fxPreset
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}


/**
 * Universal colour creator: saturation/brightness square + hue rainbow
 * bar + preview, like every standard colour picker.
 */
@Composable
private fun UniversalColourPicker(
    initial: Color,
    onPick: (Color) -> Unit
) {
    val hsv = remember {
        FloatArray(3).also {
            android.graphics.Color.colorToHSV(
                android.graphics.Color.rgb(
                    (initial.red * 255).toInt(),
                    (initial.green * 255).toInt(),
                    (initial.blue * 255).toInt()
                ), it
            )
        }
    }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var saturation by remember { mutableFloatStateOf(hsv[1]) }
    var value by remember { mutableFloatStateOf(hsv[2]) }
    val picked = Color.hsv(hue, saturation, value)
    val pureHue = Color.hsv(hue, 1f, 1f)

    fun emit() = onPick(Color.hsv(hue, saturation, value))

    // Preview bar
    Box(
        Modifier.fillMaxWidth().height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(picked)
            .border(1.dp, glassBorderBrush(0.4f), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.CenterEnd
    ) {
        Text(
            String.format(
                "#%02X%02X%02X",
                (picked.red * 255).toInt(),
                (picked.green * 255).toInt(),
                (picked.blue * 255).toInt()
            ),
            style = MaterialTheme.typography.labelMedium,
            color = if (value > 0.6f && saturation < 0.5f)
                Color.Black else Color.White,
            modifier = Modifier.padding(end = 16.dp)
        )
    }
    Spacer(Modifier.height(14.dp))

    // Saturation (x) / brightness (y) square
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(220.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.horizontalGradient(listOf(Color.White, pureHue))
            )
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    saturation = (offset.x / size.width).coerceIn(0f, 1f)
                    value = 1f - (offset.y / size.height).coerceIn(0f, 1f)
                    emit()
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    saturation = (change.position.x / size.width)
                        .coerceIn(0f, 1f)
                    value = 1f - (change.position.y / size.height)
                        .coerceIn(0f, 1f)
                    emit()
                }
            }
    ) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black)
                )
            )
        )
        val thumbX = maxWidth * saturation
        val thumbY = maxHeight * (1f - value)
        Box(
            Modifier.offset(x = thumbX - 13.dp, y = thumbY - 13.dp)
                .size(26.dp).clip(CircleShape)
                .background(picked)
                .border(3.dp, Color.White, CircleShape)
        )
    }
    Spacer(Modifier.height(16.dp))

    // Hue rainbow bar
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(30.dp)
            .clip(RoundedCornerShape(50))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        Color.Red, Color.Yellow, Color.Green, Color.Cyan,
                        Color.Blue, Color.Magenta, Color.Red
                    )
                )
            )
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    hue = (offset.x / size.width).coerceIn(0f, 1f) * 360f
                    emit()
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    hue = (change.position.x / size.width)
                        .coerceIn(0f, 1f) * 360f
                    emit()
                }
            }
    ) {
        Box(
            Modifier.offset(x = maxWidth * (hue / 360f) - 15.dp, y = 0.dp)
                .size(30.dp).clip(CircleShape)
                .background(pureHue)
                .border(3.dp, Color.White, CircleShape)
        )
    }
}
