package com.vibeplay.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.ArtistEntity
import com.vibeplay.core.database.entity.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Byte-sized in-memory LRU cache (16 MB max) for downsampled album artwork decoded off the main thread.
 * Prevents OutOfMemoryError crashes on libraries with high-resolution embedded covers.
 */
private object ArtBitmapCache {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        if (bitmap.allocationByteCount <= MAX_BYTES / 4) {
            cache.put(key, bitmap)
        }
    }
}

private fun calculateInSampleSize(srcW: Int, srcH: Int, reqSize: Int): Int {
    var sample = 1
    if (srcH > reqSize || srcW > reqSize) {
        val halfH = srcH / 2
        val halfW = srcW / 2
        while (halfH / sample >= reqSize && halfW / sample >= reqSize) {
            sample *= 2
        }
    }
    return sample.coerceAtLeast(1)
}

@Composable
fun ArtworkThumbnail(
    artUri: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 4.dp,
    fallbackTrackUri: String? = null,
) {
    val context = LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val colors = LocalAuraColors.current
    val targetPx = remember(size, density) {
        with(density) { size.roundToPx() }.coerceIn(96, 512)
    }
    val effectiveKey = when {
        !artUri.isNullOrBlank() -> artUri
        !fallbackTrackUri.isNullOrBlank() -> "embedded:$fallbackTrackUri"
        else -> null
    }
    val cacheKey = effectiveKey?.let { "$it@$targetPx" }
    var bitmap by remember(cacheKey) { mutableStateOf(cacheKey?.let { ArtBitmapCache.get(it)?.asImageBitmap() }) }

    LaunchedEffect(cacheKey, artUri, fallbackTrackUri) {
        if (cacheKey == null || bitmap != null) return@LaunchedEffect
        val decoded: Bitmap? = withContext(Dispatchers.IO) {
            try {
                var bytes: ByteArray? = null
                if (!artUri.isNullOrBlank()) {
                    bytes = when {
                        artUri.startsWith("http://") || artUri.startsWith("https://") -> {
                            val conn = java.net.URL(artUri).openConnection() as java.net.HttpURLConnection
                            conn.instanceFollowRedirects = true
                            conn.connectTimeout = 6_000
                            conn.readTimeout = 6_000
                            try {
                                if (conn.responseCode in 200..299) conn.inputStream.use { it.readBytes() } else null
                            } finally {
                                conn.disconnect()
                            }
                        }
                        artUri.startsWith("file://") -> {
                            val path = Uri.parse(artUri).path
                            val file = path?.let { java.io.File(it) }
                            if (file != null && file.exists() && file.length() > 0L) file.readBytes() else null
                        }
                        else -> {
                            val uri = Uri.parse(artUri)
                            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        }
                    }
                }
                // Fallback to embedded cover art directly from the audio track URI when cached art is missing/evicted.
                if ((bytes == null || bytes.isEmpty()) && !fallbackTrackUri.isNullOrBlank()) {
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, Uri.parse(fallbackTrackUri))
                        bytes = retriever.embeddedPicture
                    } catch (_: Throwable) {
                        bytes = null
                    } finally {
                        runCatching { retriever.release() }
                    }
                }
                if (bytes == null || bytes.isEmpty()) return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
        if (decoded != null) {
            ArtBitmapCache.put(cacheKey, decoded)
            bitmap = decoded.asImageBitmap()
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(colors.surfaceRecessed)
            .border(1.dp, colors.divider, RoundedCornerShape(cornerRadius)),
        contentAlignment = Alignment.Center,
    ) {
        val img = bitmap
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.Album,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size((size * 0.45f).coerceAtLeast(18.dp)),
            )
        }
    }
}

/**
 * Navigation destination for drill-down library detail screens.
 */
sealed interface LibraryDetailDestination {
    data class Album(val albumId: String) : LibraryDetailDestination
    data class Artist(val artistId: String) : LibraryDetailDestination
    data class Genre(val genreName: String) : LibraryDetailDestination
    data class Playlist(val playlistId: String, val playlistName: String) : LibraryDetailDestination
}

@Composable
fun AlbumDetailScreen(
    album: AlbumEntity,
    artistName: String,
    albumTracks: List<TrackEntity>,
    currentTrackId: String?,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onPlayTracks: (List<TrackEntity>, Int, Boolean) -> Unit,
    onQueueTracks: (List<TrackEntity>) -> Unit,
    onSaveSelectedAsPlaylist: (String, List<TrackEntity>) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onOpenTrackMenu: (TrackEntity) -> Unit,
    onEnrichAlbum: (() -> Unit)? = null,
    onViewAlbumMetadata: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    val orderedTracks = remember(albumTracks) {
        albumTracks.sortedWith(
            compareBy<TrackEntity> { it.discNumber ?: 1 }
                .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase() },
        )
    }
    val hasMultipleDiscs = remember(orderedTracks) {
        orderedTracks.map { it.discNumber ?: 1 }.distinct().size > 1
    }
    val discs = remember(orderedTracks) { orderedTracks.groupBy { it.discNumber ?: 1 }.toSortedMap() }
    val totalDurationMs = remember(orderedTracks) { orderedTracks.sumOf { it.durationMs.coerceAtLeast(0L) } }

    val highestTrack = remember(orderedTracks) {
        orderedTracks.maxByOrNull { (it.sampleRateHz ?: 0) + (it.bitDepth ?: 0) * 100 }
    }
    val formatBadge = highestTrack?.let {
        stringResource(
            R.string.detail_format_summary,
            it.codec ?: stringResource(R.string.track_unknown_codec),
            it.bitDepth ?: 16,
            (it.sampleRateHz ?: 44_100) / 1000,
        )
    } ?: stringResource(R.string.track_unknown_codec)

    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showSaveDialog by remember { mutableStateOf(false) }

    val artUri = album.artUri ?: orderedTracks.firstOrNull { !it.artUri.isNullOrBlank() }?.artUri

    Column(modifier = modifier.fillMaxSize().background(colors.surfaceCanvas)) {
        // Top back bar
        DetailTopBar(
            label = stringResource(R.string.detail_album_label),
            selectionMode = selectionMode,
            selectedCount = selectedIds.size,
            onBack = {
                if (selectionMode) {
                    selectionMode = false
                    selectedIds = emptySet()
                } else {
                    onBack()
                }
            },
            onToggleSelectionMode = {
                selectionMode = !selectionMode
                if (!selectionMode) selectedIds = emptySet()
            },
        )
        HorizontalDivider(thickness = 1.dp, color = colors.divider)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Album Hero Card (UAPP-style artwork + format specs)
            item {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArtworkThumbnail(
                            artUri = artUri,
                            size = 104.dp,
                            cornerRadius = 4.dp,
                            fallbackTrackUri = orderedTracks.firstOrNull()?.uri,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = album.title,
                                style = MaterialTheme.typography.headlineLarge,
                                color = colors.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = artistName,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.signalAmber,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { onOpenArtist(album.artistId) },
                            )
                            Text(
                                text = buildList {
                                    album.year?.let { add(it.toString()) }
                                    add(stringResource(R.string.count_tracks_format, orderedTracks.size))
                                    add(formatMs(totalDurationMs))
                                }.joinToString(" · "),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                            Surface(
                                shape = RoundedCornerShape(3.dp),
                                color = colors.surfaceRecessed,
                                border = BorderStroke(1.dp, colors.divider),
                            ) {
                                Text(
                                    text = formatBadge,
                                    style = mono.monoSm,
                                    color = colors.phosphorMint,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Action Row: Play All / Shuffle / Queue All
            item {
                CollectionActionBar(
                    enabled = orderedTracks.isNotEmpty(),
                    onPlayAll = { onPlayTracks(orderedTracks, 0, false) },
                    onShuffle = { onPlayTracks(orderedTracks, 0, true) },
                    onQueueAll = { onQueueTracks(orderedTracks) },
                )
            }

            if (onViewAlbumMetadata != null || onEnrichAlbum != null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (onViewAlbumMetadata != null) {
                            OutlinedButton(
                                onClick = onViewAlbumMetadata,
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_view_metadata), maxLines = 1)
                            }
                        }
                        if (onEnrichAlbum != null && orderedTracks.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onEnrichAlbum,
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_enrich), maxLines = 1)
                            }
                        }
                    }
                }
            }

            // Disc-grouped Track Selection Rows
            discs.forEach { (discNum, discTracks) ->
                if (hasMultipleDiscs) {
                    item(key = "disc-$discNum") {
                        Text(
                            text = stringResource(R.string.detail_disc_heading, discNum),
                            style = mono.monoSm,
                            color = colors.signalAmber,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                itemsIndexed(discTracks, key = { _, t -> t.id }) { idx, track ->
                    val globalIdx = orderedTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                    DetailTrackRow(
                        track = track,
                        displayNumber = track.trackNumber ?: (idx + 1),
                        subtitle = null,
                        isCurrent = track.id == currentTrackId,
                        selectionMode = selectionMode,
                        isSelected = track.id in selectedIds,
                        onClick = {
                            if (selectionMode) {
                                selectedIds = if (track.id in selectedIds) {
                                    selectedIds - track.id
                                } else {
                                    selectedIds + track.id
                                }
                            } else {
                                onPlayTracks(orderedTracks, globalIdx, false)
                            }
                        },
                        onLongClick = {
                            if (!selectionMode) {
                                selectionMode = true
                                selectedIds = setOf(track.id)
                            } else {
                                onOpenTrackMenu(track)
                            }
                        },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onOpenMenu = { onOpenTrackMenu(track) },
                    )
                }
            }
        }

        // Batch Selection Action Bar
        if (selectionMode && selectedIds.isNotEmpty()) {
            val selectedTracks = orderedTracks.filter { it.id in selectedIds }
            MultiSelectBottomBar(
                count = selectedTracks.size,
                onPlaySelected = {
                    onPlayTracks(selectedTracks, 0, false)
                    selectionMode = false
                    selectedIds = emptySet()
                },
                onQueueSelected = {
                    onQueueTracks(selectedTracks)
                    selectionMode = false
                    selectedIds = emptySet()
                },
                onSavePlaylist = { showSaveDialog = true },
            )
        }
    }

    if (showSaveDialog) {
        val selectedTracks = orderedTracks.filter { it.id in selectedIds }
        SaveSelectionPlaylistDialog(
            initialName = album.title,
            onDismiss = { showSaveDialog = false },
            onSave = { name ->
                onSaveSelectedAsPlaylist(name, selectedTracks)
                showSaveDialog = false
                selectionMode = false
                selectedIds = emptySet()
            },
        )
    }
}

@Composable
fun ArtistDetailScreen(
    artist: ArtistEntity,
    artistAlbums: List<AlbumEntity>,
    artistTracks: List<TrackEntity>,
    currentTrackId: String?,
    onBack: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenAlbumMenu: ((AlbumEntity) -> Unit)? = null,
    onPlayTracks: (List<TrackEntity>, Int, Boolean) -> Unit,
    onQueueTracks: (List<TrackEntity>) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onOpenTrackMenu: (TrackEntity) -> Unit,
    onEnrichAlbum: (() -> Unit)? = null,
    onViewAlbumMetadata: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    Column(modifier = modifier.fillMaxSize().background(colors.surfaceCanvas)) {
        DetailTopBar(
            label = stringResource(R.string.detail_artist_label),
            selectionMode = false,
            selectedCount = 0,
            onBack = onBack,
            onToggleSelectionMode = null,
        )
        HorizontalDivider(thickness = 1.dp, color = colors.divider)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surfaceRecessed)
                                .border(1.dp, colors.divider, RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Person,
                                contentDescription = null,
                                tint = colors.signalAmber,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.headlineLarge,
                                color = colors.onSurface,
                            )
                            Text(
                                text = stringResource(
                                    R.string.detail_artist_counts_format,
                                    artistAlbums.size,
                                    artistTracks.size,
                                ),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item {
                CollectionActionBar(
                    enabled = artistTracks.isNotEmpty(),
                    onPlayAll = { onPlayTracks(artistTracks, 0, false) },
                    onShuffle = { onPlayTracks(artistTracks, 0, true) },
                    onQueueAll = { onQueueTracks(artistTracks) },
                )
            }

            if (artistAlbums.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.detail_albums_heading),
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(artistAlbums, key = { it.id }) { album ->
                            val fallbackArt = artistTracks.firstOrNull {
                                it.albumId == album.id && !it.artUri.isNullOrBlank()
                            }?.artUri
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = colors.surfaceElevated,
                                border = BorderStroke(1.dp, colors.divider),
                                modifier = Modifier
                                    .width(140.dp)
                                    .clickable { onOpenAlbum(album.id) },
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ArtworkThumbnail(
                                        artUri = album.artUri ?: fallbackArt,
                                        size = 120.dp,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                        fallbackTrackUri = artistTracks.firstOrNull { it.albumId == album.id }?.uri,
                                    )
                                    Text(
                                        text = album.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = album.year?.toString()
                                                ?: stringResource(R.string.count_tracks_format, album.trackCount),
                                            style = mono.monoSm,
                                            color = colors.onSurfaceVariant,
                                        )
                                        if (onOpenAlbumMenu != null) {
                                            Icon(
                                                imageVector = Icons.Outlined.MoreVert,
                                                contentDescription = stringResource(R.string.cd_album_options),
                                                tint = colors.onSurfaceVariant,
                                                modifier = Modifier
                                                    .size(18.dp)
                                                    .clickable { onOpenAlbumMenu(album) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.detail_tracks_heading),
                    style = mono.monoSm,
                    color = colors.onSurfaceVariant,
                )
            }

            itemsIndexed(artistTracks, key = { _, t -> t.id }) { idx, track ->
                val albumTitle = artistAlbums.firstOrNull { it.id == track.albumId }?.title
                DetailTrackRow(
                    track = track,
                    displayNumber = idx + 1,
                    subtitle = albumTitle,
                    isCurrent = track.id == currentTrackId,
                    selectionMode = false,
                    isSelected = false,
                    onClick = { onPlayTracks(artistTracks, idx, false) },
                    onLongClick = { onOpenTrackMenu(track) },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onOpenMenu = { onOpenTrackMenu(track) },
                )
            }
        }
    }
}

@Composable
fun TrackCollectionDetailScreen(
    headingLabel: String,
    title: String,
    collectionTracks: List<TrackEntity>,
    artistNames: Map<String, String>,
    currentTrackId: String?,
    onBack: () -> Unit,
    onPlayTracks: (List<TrackEntity>, Int, Boolean) -> Unit,
    onQueueTracks: (List<TrackEntity>) -> Unit,
    onSaveSelectedAsPlaylist: (String, List<TrackEntity>) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onOpenTrackMenu: (TrackEntity) -> Unit,
    editableOrder: Boolean = false,
    onReorderTrack: ((fromIndex: Int, toIndex: Int) -> Unit)? = null,
    onRemoveTrack: ((index: Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val density = LocalDensity.current
    val dragStepPx = with(density) { 56.dp.toPx() }
    val latestCount by rememberUpdatedState(collectionTracks.size)
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showSaveDialog by remember { mutableStateOf(false) }

    val totalDurationMs = remember(collectionTracks) {
        collectionTracks.sumOf { it.durationMs.coerceAtLeast(0L) }
    }

    Column(modifier = modifier.fillMaxSize().background(colors.surfaceCanvas)) {
        DetailTopBar(
            label = headingLabel,
            selectionMode = selectionMode,
            selectedCount = selectedIds.size,
            onBack = {
                if (selectionMode) {
                    selectionMode = false
                    selectedIds = emptySet()
                } else {
                    onBack()
                }
            },
            onToggleSelectionMode = {
                selectionMode = !selectionMode
                if (!selectionMode) selectedIds = emptySet()
            },
        )
        HorizontalDivider(thickness = 1.dp, color = colors.divider)

        val collectionKeys = remember(collectionTracks) {
            val seen = HashMap<String, Int>(collectionTracks.size)
            collectionTracks.map { t ->
                val occurrence = seen[t.id] ?: 0
                seen[t.id] = occurrence + 1
                "${t.id}#$occurrence"
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "${stringResource(R.string.count_tracks_format, collectionTracks.size)} · ${formatMs(totalDurationMs)}",
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            item {
                CollectionActionBar(
                    enabled = collectionTracks.isNotEmpty(),
                    onPlayAll = { onPlayTracks(collectionTracks, 0, false) },
                    onShuffle = { onPlayTracks(collectionTracks, 0, true) },
                    onQueueAll = { onQueueTracks(collectionTracks) },
                )
            }
            itemsIndexed(collectionTracks, key = { idx, _ -> collectionKeys[idx] }) { idx, track ->
                val currentIdx by rememberUpdatedState(idx)
                var dragDelta by remember { mutableFloatStateOf(0f) }
                DetailTrackRow(
                    track = track,
                    displayNumber = idx + 1,
                    subtitle = artistNames[track.artistId],
                    isCurrent = track.id == currentTrackId,
                    selectionMode = selectionMode,
                    isSelected = track.id in selectedIds,
                    showDragHandle = editableOrder && !selectionMode && onReorderTrack != null,
                    onDragVertical = { delta ->
                        dragDelta += delta
                        val steps = (dragDelta / dragStepPx).toInt()
                        if (steps != 0) {
                            val target = (currentIdx + steps).coerceIn(0, (latestCount - 1).coerceAtLeast(0))
                            if (target != currentIdx) {
                                onReorderTrack?.invoke(currentIdx, target)
                            }
                            dragDelta -= steps * dragStepPx
                        }
                    },
                    onDragReset = { dragDelta = 0f },
                    onRemove = if (editableOrder && !selectionMode && onRemoveTrack != null) {
                        { onRemoveTrack(currentIdx) }
                    } else null,
                    onClick = {
                        if (selectionMode) {
                            selectedIds = if (track.id in selectedIds) selectedIds - track.id else selectedIds + track.id
                        } else {
                            onPlayTracks(collectionTracks, currentIdx, false)
                        }
                    },
                    onLongClick = {
                        if (!selectionMode) {
                            selectionMode = true
                            selectedIds = setOf(track.id)
                        } else {
                            onOpenTrackMenu(track)
                        }
                    },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onOpenMenu = { onOpenTrackMenu(track) },
                )
            }
        }

        if (selectionMode && selectedIds.isNotEmpty()) {
            val selectedTracks = collectionTracks.filter { it.id in selectedIds }
            MultiSelectBottomBar(
                count = selectedTracks.size,
                onPlaySelected = {
                    onPlayTracks(selectedTracks, 0, false)
                    selectionMode = false
                    selectedIds = emptySet()
                },
                onQueueSelected = {
                    onQueueTracks(selectedTracks)
                    selectionMode = false
                    selectedIds = emptySet()
                },
                onSavePlaylist = { showSaveDialog = true },
            )
        }
    }

    if (showSaveDialog) {
        val selectedTracks = collectionTracks.filter { it.id in selectedIds }
        SaveSelectionPlaylistDialog(
            initialName = title,
            onDismiss = { showSaveDialog = false },
            onSave = { name ->
                onSaveSelectedAsPlaylist(name, selectedTracks)
                showSaveDialog = false
                selectionMode = false
                selectedIds = emptySet()
            },
        )
    }
}

/**
 * UAPP-inspired Track Action Overflow Sheet (`MoreVert` or long-press on any track).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackActionSheet(
    track: TrackEntity,
    artistName: String,
    albumTitle: String,
    onPlayNow: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onToggleFavorite: () -> Unit,
    onGoToAlbum: () -> Unit,
    onGoToArtist: () -> Unit,
    onShowInfo: () -> Unit,
    onEnrichMetadata: () -> Unit,
    onFetchLyricsOnline: () -> Unit,
    onImportLocalLyrics: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                ArtworkThumbnail(artUri = track.artUri, size = 48.dp, fallbackTrackUri = track.uri)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$artistName · $albumTitle",
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = colors.divider)

            SheetActionItem(Icons.Outlined.PlayArrow, stringResource(R.string.action_play_now)) {
                onDismiss(); onPlayNow()
            }
            SheetActionItem(Icons.AutoMirrored.Outlined.PlaylistPlay, stringResource(R.string.action_play_next)) {
                onDismiss(); onPlayNext()
            }
            SheetActionItem(Icons.AutoMirrored.Outlined.QueueMusic, stringResource(R.string.action_add_to_queue)) {
                onDismiss(); onAddToQueue()
            }
            SheetActionItem(
                if (track.isFavorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                if (track.isFavorite) stringResource(R.string.action_remove_favorite) else stringResource(R.string.action_add_favorite),
            ) {
                onDismiss(); onToggleFavorite()
            }
            SheetActionItem(Icons.Outlined.Album, stringResource(R.string.action_go_to_album)) {
                onDismiss(); onGoToAlbum()
            }
            SheetActionItem(Icons.Outlined.Person, stringResource(R.string.action_go_to_artist)) {
                onDismiss(); onGoToArtist()
            }
            SheetActionItem(Icons.Outlined.Info, stringResource(R.string.action_track_info)) {
                onDismiss(); onShowInfo()
            }
            HorizontalDivider(thickness = 1.dp, color = colors.divider)
            SheetActionItem(Icons.Outlined.AutoFixHigh, stringResource(R.string.action_enrich_metadata)) {
                onDismiss(); onEnrichMetadata()
            }
            SheetActionItem(Icons.Outlined.CloudDownload, stringResource(R.string.action_fetch_lyrics_online)) {
                onDismiss(); onFetchLyricsOnline()
            }
            SheetActionItem(Icons.Outlined.Lyrics, stringResource(R.string.action_import_lrc)) {
                onDismiss(); onImportLocalLyrics()
            }
        }
    }
}

/**
 * Full Song Metadata Dialog with direct Enrich action.
 */
@Composable
fun TrackTechnicalInfoDialog(
    track: TrackEntity,
    artistName: String,
    albumTitle: String,
    albumArtistName: String = artistName,
    onEnrichMetadata: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val unset = stringResource(R.string.info_not_set)
    val dateFmt = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text(stringResource(R.string.info_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InfoSpecRow(stringResource(R.string.info_title), track.title)
                InfoSpecRow(stringResource(R.string.info_artist), artistName.ifBlank { unset })
                InfoSpecRow(stringResource(R.string.info_album), albumTitle.ifBlank { unset })
                if (albumArtistName.isNotBlank()) {
                    InfoSpecRow(stringResource(R.string.info_album_artist), albumArtistName)
                }
                InfoSpecRow(stringResource(R.string.info_genre), track.genre.ifBlank { unset })
                InfoSpecRow(stringResource(R.string.info_year), track.year?.toString() ?: unset)
                if (track.trackNumber != null) {
                    InfoSpecRow(stringResource(R.string.info_track_num), track.trackNumber.toString())
                }
                if (track.discNumber != null) {
                    InfoSpecRow(stringResource(R.string.info_disc_num), track.discNumber.toString())
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                InfoSpecRow(stringResource(R.string.info_codec), track.codec ?: stringResource(R.string.track_unknown_codec))
                InfoSpecRow(stringResource(R.string.info_sample_rate), "${track.sampleRateHz ?: 0} Hz")
                InfoSpecRow(stringResource(R.string.info_bit_depth), "${track.bitDepth ?: 16}-bit")
                InfoSpecRow(stringResource(R.string.info_channels), "${track.channels ?: 2} ch")
                track.bitrateKbps?.let { InfoSpecRow(stringResource(R.string.info_bitrate), "$it kbps") }
                InfoSpecRow(stringResource(R.string.info_duration), formatMs(track.durationMs))
                val flags = buildList {
                    if (track.isDsd) add("DSD")
                    if (track.isAtmos) add("ATMOS")
                }.joinToString(" · ")
                if (flags.isNotEmpty()) {
                    InfoSpecRow(stringResource(R.string.info_flags), flags)
                }
                track.bpm?.let { InfoSpecRow(stringResource(R.string.info_bpm), "%.1f BPM".format(it)) }
                if (!track.musicalKey.isNullOrBlank()) {
                    InfoSpecRow(
                        stringResource(R.string.info_key),
                        listOfNotNull(track.musicalKey, track.musicalScale, track.camelotKey).joinToString(" "),
                    )
                }
                track.danceability?.let { InfoSpecRow(stringResource(R.string.info_danceability), "%.2f".format(it)) }
                track.energy?.let { InfoSpecRow(stringResource(R.string.info_energy), "%.2f".format(it)) }
                track.replayGainTrackDb?.let {
                    InfoSpecRow(stringResource(R.string.info_replaygain), "%+.2f dB".format(it))
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                InfoSpecRow(stringResource(R.string.info_play_count), "${track.playCount}")
                if (track.addedAtMs > 0L) {
                    InfoSpecRow(stringResource(R.string.info_added_at), dateFmt.format(java.util.Date(track.addedAtMs)))
                }
                track.lastPlayedAtMs?.takeIf { it > 0L }?.let {
                    InfoSpecRow(stringResource(R.string.info_last_played), dateFmt.format(java.util.Date(it)))
                }
                track.artUri?.takeIf { it.isNotBlank() }?.let {
                    InfoSpecRow(stringResource(R.string.info_artwork), it)
                }
                Text(
                    text = "${stringResource(R.string.info_source)}: ${track.uri}",
                    style = mono.monoSm,
                    color = colors.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        dismissButton = if (onEnrichMetadata != null) {
            {
                TextButton(onClick = { onDismiss(); onEnrichMetadata() }) {
                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.phosphorMint)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.action_enrich), color = colors.phosphorMint)
                }
            }
        } else null,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close), color = colors.signalAmber)
            }
        },
    )
}

/**
 * Album Action Overflow Sheet (`MoreVert` on any album row/card).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumActionSheet(
    album: AlbumEntity,
    artistName: String,
    fallbackArtUri: String?,
    onPlayNow: () -> Unit,
    onShuffle: () -> Unit,
    onAddToQueue: () -> Unit,
    onGoToArtist: () -> Unit,
    onViewMetadata: () -> Unit,
    onEnrichMetadata: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                ArtworkThumbnail(artUri = album.artUri ?: fallbackArtUri, size = 48.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = album.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = artistName,
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = colors.divider)

            SheetActionItem(Icons.Outlined.PlayArrow, stringResource(R.string.action_play_all)) {
                onDismiss(); onPlayNow()
            }
            SheetActionItem(Icons.Outlined.Shuffle, stringResource(R.string.action_shuffle)) {
                onDismiss(); onShuffle()
            }
            SheetActionItem(Icons.AutoMirrored.Outlined.QueueMusic, stringResource(R.string.action_add_to_queue)) {
                onDismiss(); onAddToQueue()
            }
            SheetActionItem(Icons.Outlined.Person, stringResource(R.string.action_go_to_artist)) {
                onDismiss(); onGoToArtist()
            }
            HorizontalDivider(thickness = 1.dp, color = colors.divider)
            SheetActionItem(Icons.Outlined.Info, stringResource(R.string.action_view_metadata)) {
                onDismiss(); onViewMetadata()
            }
            SheetActionItem(Icons.Outlined.AutoFixHigh, stringResource(R.string.action_enrich_metadata)) {
                onDismiss(); onEnrichMetadata()
            }
        }
    }
}

/**
 * Full Album Metadata Dialog with direct Enrich action.
 */
@Composable
fun AlbumMetadataDialog(
    album: AlbumEntity,
    artistName: String,
    albumTracks: List<TrackEntity>,
    onEnrichAlbum: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val colors = LocalAuraColors.current
    val unset = stringResource(R.string.info_not_set)

    val totalDurationMs = remember(albumTracks) { albumTracks.sumOf { it.durationMs.coerceAtLeast(0L) } }
    val discCount = remember(albumTracks) { albumTracks.map { it.discNumber ?: 1 }.distinct().size.coerceAtLeast(1) }
    val genres = remember(albumTracks) {
        albumTracks.mapNotNull { it.genre.trim().takeIf { g -> g.isNotEmpty() } }.distinct().joinToString(", ")
    }
    val formats = remember(albumTracks) {
        albumTracks.map { t ->
            "${t.codec ?: "PCM"} ${t.bitDepth ?: 16}/${(t.sampleRateHz ?: 44_100) / 1000}"
        }.distinct().take(3).joinToString(" · ")
    }
    val bpms = remember(albumTracks) { albumTracks.mapNotNull { it.bpm } }
    val totalPlays = remember(albumTracks) { albumTracks.sumOf { it.playCount } }
    val favoritesCount = remember(albumTracks) { albumTracks.count { it.isFavorite } }
    val artUri = album.artUri ?: albumTracks.firstOrNull { !it.artUri.isNullOrBlank() }?.artUri

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text(stringResource(R.string.album_info_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InfoSpecRow(stringResource(R.string.info_album), album.title)
                InfoSpecRow(stringResource(R.string.info_album_artist), artistName.ifBlank { unset })
                InfoSpecRow(stringResource(R.string.info_year), album.year?.toString() ?: unset)
                InfoSpecRow(stringResource(R.string.info_genre), genres.ifBlank { unset })
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                InfoSpecRow(stringResource(R.string.detail_tracks_heading), albumTracks.size.toString())
                InfoSpecRow(stringResource(R.string.info_discs), discCount.toString())
                InfoSpecRow(stringResource(R.string.info_total_duration), formatMs(totalDurationMs))
                InfoSpecRow(stringResource(R.string.info_formats), formats.ifBlank { unset })
                if (bpms.isNotEmpty()) {
                    val min = bpms.minOrNull()?.toInt() ?: 0
                    val max = bpms.maxOrNull()?.toInt() ?: 0
                    InfoSpecRow(
                        stringResource(R.string.info_bpm_range),
                        if (min == max) "$min BPM" else "$min–$max BPM",
                    )
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                InfoSpecRow(stringResource(R.string.info_play_count), totalPlays.toString())
                InfoSpecRow(stringResource(R.string.info_favorites), favoritesCount.toString())
                artUri?.takeIf { it.isNotBlank() }?.let {
                    InfoSpecRow(stringResource(R.string.info_artwork), it)
                }
            }
        },
        dismissButton = if (onEnrichAlbum != null && albumTracks.isNotEmpty()) {
            {
                TextButton(onClick = { onDismiss(); onEnrichAlbum() }) {
                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.phosphorMint)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.action_enrich), color = colors.phosphorMint)
                }
            }
        } else null,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close), color = colors.signalAmber)
            }
        },
    )
}

@Composable
private fun InfoSpecRow(label: String, value: String) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = mono.monoSm, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = mono.monoSm,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SheetActionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = LocalAuraColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.signalAmber, modifier = Modifier.size(20.dp))
        Text(text = label, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
    }
}

@Composable
private fun DetailTopBar(
    label: String,
    selectionMode: Boolean,
    selectedCount: Int,
    onBack: () -> Unit,
    onToggleSelectionMode: (() -> Unit)?,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceRecessed)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable(onClick = onBack)
                .padding(end = 8.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.cd_back),
                tint = colors.signalAmber,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = if (selectionMode) {
                    stringResource(R.string.detail_selected_count, selectedCount)
                } else {
                    label
                },
                style = mono.monoMd,
                color = colors.onSurface,
            )
        }
        if (onToggleSelectionMode != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (selectionMode) colors.surfaceActive else colors.surfaceElevated)
                    .border(1.dp, if (selectionMode) colors.signalAmber else colors.divider, RoundedCornerShape(4.dp))
                    .clickable(onClick = onToggleSelectionMode),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Checklist,
                    contentDescription = stringResource(R.string.cd_multi_select),
                    tint = if (selectionMode) colors.signalAmber else colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun CollectionActionBar(
    enabled: Boolean,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onQueueAll: () -> Unit,
) {
    val colors = LocalAuraColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = onPlayAll,
            enabled = enabled,
            shape = RoundedCornerShape(4.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.signalAmber,
                contentColor = colors.onControlActive,
            ),
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(stringResource(R.string.action_play_all), maxLines = 1)
        }
        OutlinedButton(
            onClick = onShuffle,
            enabled = enabled,
            shape = RoundedCornerShape(4.dp),
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Outlined.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(stringResource(R.string.action_shuffle), maxLines = 1)
        }
        OutlinedButton(
            onClick = onQueueAll,
            enabled = enabled,
            shape = RoundedCornerShape(4.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.QueueMusic,
                contentDescription = stringResource(R.string.action_add_to_queue),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailTrackRow(
    track: TrackEntity,
    displayNumber: Int,
    subtitle: String?,
    isCurrent: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    showDragHandle: Boolean = false,
    onDragVertical: ((Float) -> Unit)? = null,
    onDragReset: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    Surface(
        shape = RoundedCornerShape(4.dp),
        color = when {
            isSelected -> colors.surfaceActive
            isCurrent -> colors.surfaceRecessed
            else -> colors.surfaceElevated
        },
        border = BorderStroke(
            1.dp,
            when {
                isSelected || isCurrent -> colors.signalAmber
                else -> colors.divider
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = if (isSelected) colors.signalAmber else colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            } else if (showDragHandle && onDragVertical != null) {
                Icon(
                    imageVector = Icons.Outlined.DragHandle,
                    contentDescription = stringResource(R.string.cd_drag_reorder),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .pointerInput(track.id) {
                            detectVerticalDragGestures(
                                onDragStart = { onDragReset?.invoke() },
                                onDragEnd = { onDragReset?.invoke() },
                                onDragCancel = { onDragReset?.invoke() },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    onDragVertical(dragAmount)
                                },
                            )
                        },
                )
            } else {
                Text(
                    text = "%02d".format(displayNumber),
                    style = mono.monoSm,
                    color = if (isCurrent) colors.signalAmber else colors.onSurfaceVariant,
                    modifier = Modifier.width(24.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isCurrent) colors.signalAmber else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "${track.bitDepth ?: 16}/${(track.sampleRateHz ?: 44_100) / 1000} · ${formatMs(track.durationMs)}",
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            Icon(
                imageVector = if (track.isFavorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = stringResource(R.string.cd_toggle_favorite),
                tint = if (track.isFavorite) colors.signalAmber else colors.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .clickable(onClick = onToggleFavorite),
            )
            if (onRemove != null) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.cd_remove_item),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(onClick = onRemove),
                )
            }
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = stringResource(R.string.cd_track_options),
                tint = colors.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .clickable(onClick = onOpenMenu),
            )
        }
    }
}

@Composable
private fun MultiSelectBottomBar(
    count: Int,
    onPlaySelected: () -> Unit,
    onQueueSelected: () -> Unit,
    onSavePlaylist: () -> Unit,
) {
    val colors = LocalAuraColors.current
    Column(modifier = Modifier.fillMaxWidth().background(colors.surfaceRecessed)) {
        HorizontalDivider(thickness = 1.dp, color = colors.signalAmber)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.detail_selected_count, count),
                style = MaterialTheme.typography.labelLarge,
                color = colors.signalAmber,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onPlaySelected) {
                    Text(stringResource(R.string.action_play_now), color = colors.onSurface)
                }
                TextButton(onClick = onQueueSelected) {
                    Text(stringResource(R.string.action_queue), color = colors.phosphorMint)
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.PlaylistAdd,
                    contentDescription = stringResource(R.string.action_save),
                    tint = colors.signalAmber,
                    modifier = Modifier
                        .size(22.dp)
                        .clickable(onClick = onSavePlaylist)
                        .padding(start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SaveSelectionPlaylistDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val colors = LocalAuraColors.current
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text(stringResource(R.string.detail_save_selection_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.smart_save_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (name.trim().isNotEmpty()) onSave(name.trim()) }) {
                Text(stringResource(R.string.action_save), color = colors.signalAmber)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
