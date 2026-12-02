@file:Suppress(
    "ktlint:standard:function-naming",
    "FunctionNaming",
    "MagicNumber",
    "ForbiddenImport",
    "TooManyFunctions",
)

package com.clibeats.presentation.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clibeats.data.cache.AppStorage
import com.clibeats.data.cache.CacheUsage
import com.clibeats.data.local.dao.DownloadedSongItem
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.presentation.component.TuiButton
import com.clibeats.presentation.theme.CliBeatsTextPrimary
import com.clibeats.presentation.theme.CliBeatsTextSecondary
import com.clibeats.presentation.theme.LocalAccentColor

private const val BYTES_PER_MB = 1048576L
private const val MB_PER_GB = 1024
private const val BYTES_PER_GB = BYTES_PER_MB * MB_PER_GB

/** Sizes in settings are MB or GB only: "0 MB", "3.4 MB", "512 MB", "1.25 GB". */
@Suppress("ReturnCount")
internal fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    if (bytes >= BYTES_PER_GB) {
        val gb = bytes.toDouble() / BYTES_PER_GB
        return "${trimZeros(String.format(java.util.Locale.US, "%.2f", gb))} GB"
    }
    val mb = bytes.toDouble() / BYTES_PER_MB
    val text = if (mb >= 100) "%.0f" else "%.1f"
    return "${trimZeros(String.format(java.util.Locale.US, text, mb.coerceAtLeast(0.1)))} MB"
}

/** A limit picked in MB: "256 MB", "1 GB", "2 GB". */
internal fun formatMb(mb: Int): String =
    if (mb >= MB_PER_GB && mb % MB_PER_GB == 0) "${mb / MB_PER_GB} GB" else formatSize(mb * BYTES_PER_MB)

private fun trimZeros(number: String): String = if ('.' in number) number.trimEnd('0').trimEnd('.') else number

/** State + actions for exporting downloaded songs to a folder the user picks. */
internal class MoveFromCacheUi(
    val isMoving: Boolean = false,
    val message: String? = null,
    val onMoveAll: () -> Unit = {},
    val onMoveSingle: (String) -> Unit = {},
)

/** What Storage & cache can do besides the two caches and lyrics. */
internal class StorageActions(
    val onClearLocalCovers: () -> Unit = {},
    val onClearTempFiles: () -> Unit = {},
    val onOpenDownloads: () -> Unit = {},
)

/**
 * Settings → Storage & cache: everything CLIBeats takes on the phone, with the same total as Android's App info,
 * split into what can be cleared here and what's kept (and why).
 */
@Suppress("LongParameterList", "LongMethod")
@Composable
internal fun StorageSettingsBlock(
    cacheUsage: CacheUsage,
    artworkCacheMb: Int,
    songCacheMb: Int,
    downloadedBytes: Long,
    onArtworkLimitChange: (Int) -> Unit,
    onSongLimitChange: (Int) -> Unit,
    onClearArtworkCache: () -> Unit,
    onClearSongCache: () -> Unit,
    lyrics: LyricsStorage = LyricsStorage(),
    storage: AppStorage? = null,
    actions: StorageActions = StorageActions(),
) {
    val accent = LocalAccentColor.current
    val localCovers = storage?.localCovers ?: 0L
    val tempFiles = storage?.tempFiles ?: 0L
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsPanel {
            Text(
                text = "CLIBEATS USES",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = storage?.let { formatSize(it.total) } ?: "measuring…",
                style = MaterialTheme.typography.headlineSmall,
                color = accent,
            )
            if (storage != null) {
                StorageBar(storage)
                Column {
                    PanelNote("Same total as Android's App info → Storage.")
                    PanelNote("Clear any part below; downloads stay.")
                }
            }
        }
        SettingsPanel(label = "Can be cleared") {
            CacheRow(
                label = "Songs cache",
                hint = "Replays use no data.",
                usedBytes = cacheUsage.songBytes,
                options = AppPreferences.SONG_CACHE_OPTIONS_MB,
                selectedMb = songCacheMb,
                onSelect = onSongLimitChange,
                onClear = onClearSongCache,
            )
            StorageDivider()
            CacheRow(
                label = "Cover art cache",
                hint = "Pictures from YouTube Music.",
                usedBytes = cacheUsage.artworkBytes,
                options = AppPreferences.ARTWORK_CACHE_OPTIONS_MB,
                selectedMb = artworkCacheMb,
                onSelect = onArtworkLimitChange,
                onClear = onClearArtworkCache,
            )
            // Only with local music: there's nothing to show (or clear) without it.
            if (localCovers > 0L) {
                StorageDivider()
                SizeLine(
                    title = "Local song covers",
                    value = formatSize(localCovers),
                    hint = "From your music files; read again.",
                    action = "Clear",
                    actionColor = MaterialTheme.colorScheme.error,
                    actionDescription = "Clear local song covers",
                    onAction = actions.onClearLocalCovers,
                )
            }
            if (lyrics.songs > 0) {
                StorageDivider()
                LyricsRow(lyrics)
            }
            if (tempFiles > 0L) {
                StorageDivider()
                SizeLine(
                    title = "Temporary files",
                    value = formatSize(tempFiles),
                    hint = "Leftovers of exports and shares.",
                    action = "Clear",
                    actionColor = MaterialTheme.colorScheme.error,
                    actionDescription = "Clear temporary files",
                    onAction = actions.onClearTempFiles,
                )
            }
            Column {
                PanelNote("Full caches drop the oldest first.")
                PanelNote("Clearing never touches downloads.")
            }
        }
        SettingsPanel(label = "Kept") {
            val downloads = maxOf(downloadedBytes, storage?.downloads ?: 0L)
            SizeLine(
                title = "Downloads",
                value = if (downloads > 0L) formatSize(downloads) else "Nothing downloaded",
                hint = "Songs saved for offline.",
                action = if (downloads > 0L) "Manage" else null,
                actionColor = accent,
                actionDescription = "Manage downloads",
                onAction = actions.onOpenDownloads,
            )
            StorageDivider()
            SizeLine(
                title = "Library & settings",
                value = formatSize(storage?.library ?: 0L),
                hint = "Playlists, likes, history, backups.",
            )
            StorageDivider()
            SizeLine(
                title = "App & Android files",
                value = formatSize(storage?.appAndSystem ?: 0L),
                hint = "The app and its compiled code.",
            )
            PanelNote("Android manages these; it can't be cleared.")
        }
    }
}

/** One sentence under a panel, on its own line. */
@Composable
private fun PanelNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun StorageDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

/** One bar split into what can be cleared (accent) and what's kept (dim), with a legend. */
@Composable
private fun StorageBar(storage: AppStorage) {
    val accent = LocalAccentColor.current
    val kept = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val total = storage.total.coerceAtLeast(1L).toFloat()
    val clearable = (storage.clearable / total).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth().height(8.dp).clip(SettingsShape)) {
            if (clearable > 0f) Box(Modifier.weight(clearable).fillMaxHeight().background(accent))
            if (clearable < 1f) Box(Modifier.weight(1f - clearable).fillMaxHeight().background(kept))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Legend(color = accent, text = "can be cleared ${formatSize(storage.clearable)}")
            Legend(color = kept, text = "kept ${formatSize(storage.total - storage.clearable)}")
        }
    }
}

@Composable
private fun Legend(
    color: Color,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, SettingsShape))
        Text(
            text = " $text",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** Settings → Downloads: every downloaded song, exporting copies to a folder, or removing one or all. */
@Suppress("LongMethod")
@Composable
internal fun DownloadsSettingsBlock(
    downloadedItems: List<DownloadedSongItem>,
    downloadedBytes: Long,
    onDeleteDownload: (String) -> Unit,
    onClearAll: () -> Unit,
    moveCache: MoveFromCacheUi = MoveFromCacheUi(),
) {
    val accent = LocalAccentColor.current
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsPanel {
            Text(
                text = if (downloadedItems.size == 1) "1 song" else "${downloadedItems.size} songs",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = formatSize(downloadedBytes), style = MaterialTheme.typography.headlineSmall, color = accent)
            Text(
                text =
                    "Saved for offline in the best quality YouTube Music has, with their covers and lyrics. " +
                        "Export copies them to a folder and keeps them downloaded here.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Opus (.opus) with title, artist, album, cover and available lyrics embedded.",
                style = MaterialTheme.typography.labelSmall,
                color = accent,
            )
            if (downloadedItems.isNotEmpty()) {
                TuiButton(
                    text = if (moveCache.isMoving) "EXPORTING..." else "EXPORT TO FOLDER",
                    enabled = !moveCache.isMoving,
                    onClick = moveCache.onMoveAll,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Export downloaded songs to folder" },
                )
                TuiButton(
                    text = "DELETE ALL DOWNLOADS",
                    enabled = !moveCache.isMoving,
                    onClick = onClearAll,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Delete all downloaded songs" },
                )
            }
            moveCache.message?.let { message ->
                Text(
                    text = "> $message",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                )
            }
        }
        if (downloadedItems.isNotEmpty()) {
            SettingsPanel(label = "Songs") {
                downloadedItems.forEach { item ->
                    ManageDownloadItemRow(
                        item = item,
                        onMove = { moveCache.onMoveSingle(item.songId) },
                        onDelete = { onDeleteDownload(item.songId) },
                        moveEnabled = !moveCache.isMoving,
                    )
                }
            }
        }
    }
}

/** Saved lyrics for the Storage block: how many songs, their size, the most kept, and clearing them. */
internal class LyricsStorage(
    val songs: Int = 0,
    val bytes: Long = 0L,
    val limit: Int = 0,
    val onClear: () -> Unit = {},
)

/** A title, its size, an optional one-line hint, and an optional small text button at the end (Clear, Manage...). */
@Suppress("LongParameterList")
@Composable
private fun SizeLine(
    title: String,
    value: String,
    hint: String? = null,
    action: String? = null,
    actionColor: Color = Color.Unspecified,
    actionDescription: String = "",
    onAction: () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            )
            if (hint != null) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (action != null) {
            TextButton(
                onClick = onAction,
                modifier = Modifier.semantics { contentDescription = actionDescription },
            ) {
                Text(action, style = MaterialTheme.typography.labelMedium, color = actionColor)
            }
        }
    }
}

private fun thousands(n: Int): String = String.format(java.util.Locale.US, "%,d", n)

@Composable
private fun LyricsRow(lyrics: LyricsStorage) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SizeLine(
            title = "Saved lyrics",
            value = "${thousands(lyrics.songs)} songs · ${formatSize(lyrics.bytes)}",
            hint = "Up to ${thousands(lyrics.limit)}; downloads keep theirs.",
            action = "Clear",
            actionColor = MaterialTheme.colorScheme.error,
            actionDescription = "Clear saved lyrics",
            onAction = lyrics.onClear,
        )
        UsageBar(fraction = if (lyrics.limit > 0) lyrics.songs.toFloat() / lyrics.limit else 0f)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongParameterList")
@Composable
private fun CacheRow(
    label: String,
    hint: String,
    usedBytes: Long,
    options: List<Int>,
    selectedMb: Int,
    onSelect: (Int) -> Unit,
    onClear: () -> Unit,
) {
    val accent = LocalAccentColor.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SizeLine(
            title = label,
            value = "${formatSize(usedBytes)} of ${formatMb(selectedMb)}",
            hint = hint,
            action = "Clear",
            actionColor = MaterialTheme.colorScheme.error,
            actionDescription = "Clear ${label.lowercase()} cache",
            onAction = onClear,
        )
        UsageBar(fraction = usedBytes.toFloat() / (selectedMb * BYTES_PER_MB).coerceAtLeast(1L))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { mb ->
                val isSelected = mb == selectedMb
                val shape = SettingsShape
                Text(
                    text = formatMb(mb),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) readableOn(accent) else MaterialTheme.colorScheme.onSurface,
                    modifier =
                        Modifier
                            .clip(shape)
                            .background(if (isSelected) accent else Color.Transparent)
                            .border(1.dp, if (isSelected) accent else MaterialTheme.colorScheme.outlineVariant, shape)
                            .semantics { selected = isSelected }
                            .clickable(role = Role.RadioButton) { onSelect(mb) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
internal fun ManageDownloadsDialog(
    downloadedItems: List<DownloadedSongItem>,
    onDeleteDownload: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("> storage --downloads (${downloadedItems.size})") },
        text = {
            if (downloadedItems.isEmpty()) {
                Text("No downloaded songs.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(downloadedItems, key = { it.songId }) { item ->
                        ManageDownloadItemRow(item = item, onDelete = { onDeleteDownload(item.songId) })
                    }
                }
            }
        },
        confirmButton = {
            if (downloadedItems.isNotEmpty()) {
                TextButton(onClick = onClearAll) {
                    Text("CLEAR ALL", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("CLOSE") }
        },
    )
}

@Composable
private fun ManageDownloadItemRow(
    item: DownloadedSongItem,
    onDelete: () -> Unit,
    onMove: (() -> Unit)? = null,
    moveEnabled: Boolean = true,
) {
    val accent = LocalAccentColor.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                color = CliBeatsTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${item.artist} · ${formatSize(item.sizeBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = CliBeatsTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onMove != null) {
                Text(
                    text = "[ EXPORT ]",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (moveEnabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier
                            .semantics { contentDescription = "Export ${item.title} to folder" }
                            .clickable(enabled = moveEnabled, onClick = onMove)
                            .padding(4.dp),
                )
            }
            Text(
                text = "[ REMOVE ]",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.clickable(onClick = onDelete).padding(4.dp),
            )
        }
    }
}
