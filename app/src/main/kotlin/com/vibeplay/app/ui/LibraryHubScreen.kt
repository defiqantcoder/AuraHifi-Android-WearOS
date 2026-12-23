package com.vibeplay.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplay.app.R
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.audio.DacDevice
import com.vibeplay.core.audio.NativeUac2Bridge
import com.vibeplay.core.audio.OutputType
import com.vibeplay.core.database.SafLibraryScanner
import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.ArtistEntity
import com.vibeplay.core.database.entity.LibraryFolderEntity
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.database.entity.TrackEntity
import kotlinx.coroutines.launch

enum class LibraryTab {
    TRACKS,
    ALBUMS,
    ARTISTS,
    ALBUM_ARTISTS,
    GENRES,
    FOLDERS,
    FAVORITES,
    PLAYLISTS,
}

enum class TrackSortOption {
    TITLE,
    ARTIST,
    ADDED_AT,
    SAMPLE_RATE,
    PLAY_COUNT,
}

@Composable
fun LibraryHubScreen(
    tracks: List<TrackEntity>,
    albums: List<AlbumEntity>,
    artists: List<ArtistEntity>,
    folders: List<LibraryFolderEntity>,
    playlists: List<PlaylistEntity>,
    currentTrackId: String?,
    activeDevice: DacDevice?,
    isScanning: Boolean,
    searchQuery: String,
    showSearchBar: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onAddMusicFolder: () -> Unit,
    onRescanFolders: (() -> Unit)? = null,
    onPlayTracks: (List<TrackEntity>, Int) -> Unit,
    onShuffleTracks: ((List<TrackEntity>) -> Unit)? = null,
    onToggleFavorite: (TrackEntity) -> Unit,
    onOpenAlbum: (AlbumEntity) -> Unit,
    onOpenArtist: (ArtistEntity) -> Unit,
    onOpenGenre: (String) -> Unit,
    onOpenPlaylist: (PlaylistEntity) -> Unit,
    onOpenTrackMenu: (TrackEntity) -> Unit,
    onOpenAlbumMenu: ((AlbumEntity) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var selectedTab by rememberSaveable { mutableStateOf(LibraryTab.TRACKS) }
    var sortOption by rememberSaveable { mutableStateOf(TrackSortOption.TITLE) }
    var sortAscending by rememberSaveable { mutableStateOf(true) }

    // Per-section independent search queries so searching one tab never filters another
    var tabQueries by remember { mutableStateOf<Map<LibraryTab, String>>(emptyMap()) }
    val activeQuery = tabQueries[selectedTab] ?: ""

    val updateSectionQuery: (String) -> Unit = { next ->
        tabQueries = tabQueries + (selectedTab to next)
    }

    val artistNames = remember(artists) { artists.associateBy({ it.id }, { it.name }) }
    val artistsById = remember(artists) { artists.associateBy { it.id } }
    val albumNames = remember(albums) { albums.associateBy({ it.id }, { it.title }) }
    val tracksByAlbumId = remember(tracks) { tracks.groupBy { it.albumId } }

    val filteredTracks = remember(tracks, activeQuery, sortOption, sortAscending, artistNames, albumNames) {
        val q = activeQuery.trim().lowercase()
        tracks.filter { t ->
            if (q.isEmpty()) true
            else {
                t.title.lowercase().contains(q) ||
                    artistNames[t.artistId].orEmpty().lowercase().contains(q) ||
                    albumNames[t.albumId].orEmpty().lowercase().contains(q) ||
                    t.genre.lowercase().contains(q)
            }
        }.let { list ->
            val comparator = when (sortOption) {
                TrackSortOption.TITLE -> compareBy<TrackEntity> { it.title.lowercase() }
                TrackSortOption.ARTIST -> compareBy { artistNames[it.artistId].orEmpty().lowercase() }
                TrackSortOption.ADDED_AT -> compareBy { it.addedAtMs }
                TrackSortOption.SAMPLE_RATE -> compareBy { it.sampleRateHz ?: 0 }
                TrackSortOption.PLAY_COUNT -> compareBy { it.playCount }
            }
            if (sortAscending) list.sortedWith(comparator) else list.sortedWith(comparator.reversed())
        }
    }

    val favoriteTracks = remember(filteredTracks) { filteredTracks.filter { it.isFavorite } }

    val filteredAlbums = remember(albums, activeQuery, artistNames) {
        val q = activeQuery.trim()
        albums.filter {
            q.isEmpty() ||
                it.title.contains(q, ignoreCase = true) ||
                artistNames[it.artistId].orEmpty().contains(q, ignoreCase = true)
        }.sortedBy { it.title.lowercase() }
    }

    val filteredArtists = remember(artists, tracks, activeQuery) {
        val q = activeQuery.trim()
        val trackArtistIds = tracks.map { it.artistId }.toSet()
        artists.filter { artist ->
            (artist.id in trackArtistIds || artist.trackCount > 0) &&
                (q.isEmpty() || artist.name.contains(q, ignoreCase = true))
        }.sortedBy { it.name.lowercase() }
    }

    // Album Artists strictly show main/primary artists (stripping featured guests like "feat.", "ft.", ",")
    val albumArtists = remember(albums, artistsById, tracksByAlbumId, activeQuery) {
        val q = activeQuery.trim()
        albums
            .groupBy { al ->
                val rawName = artistsById[al.artistId]?.name.orEmpty()
                SafLibraryScanner.extractPrimaryArtist(rawName).lowercase()
            }
            .mapNotNull { (normalizedKey, groupedAlbums) ->
                if (normalizedKey.isBlank()) return@mapNotNull null
                // Prefer the ArtistEntity whose name is already the clean primary artist name
                val canonicalArtist = groupedAlbums
                    .mapNotNull { artistsById[it.artistId] }
                    .minByOrNull { it.name.length }
                    ?: return@mapNotNull null
                val displayName = SafLibraryScanner.extractPrimaryArtist(canonicalArtist.name)
                if (q.isNotEmpty() && !displayName.contains(q, ignoreCase = true)) {
                    return@mapNotNull null
                }
                val albumTrackTotal = groupedAlbums.sumOf { al ->
                    tracksByAlbumId[al.id]?.size ?: al.trackCount
                }
                Triple(canonicalArtist.copy(name = displayName), groupedAlbums.size, albumTrackTotal)
            }
            .sortedBy { it.first.name.lowercase() }
    }

    val genresList = remember(tracks, activeQuery) {
        val q = activeQuery.trim()
        tracks
            .groupBy { it.genre.ifBlank { "Uncategorized" } }
            .filter { (genre, _) -> q.isEmpty() || genre.contains(q, ignoreCase = true) }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
            .entries
            .toList()
    }

    val filteredFolders = remember(folders, activeQuery) {
        val q = activeQuery.trim()
        folders.filter { q.isEmpty() || it.displayName.contains(q, ignoreCase = true) }
    }

    val filteredPlaylists = remember(playlists, activeQuery) {
        val q = activeQuery.trim()
        playlists.filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) }
    }

    val activeListTracks = if (selectedTab == LibraryTab.FAVORITES) favoriteTracks else filteredTracks

    // Determine fast-scroll labels and jump targets for the active tab
    val fastScrollKeys: List<Pair<Char, Int>> = remember(
        selectedTab,
        sortOption,
        activeListTracks,
        filteredAlbums,
        filteredArtists,
        albumArtists,
        genresList,
        artistNames,
    ) {
        fun indexLabels(labels: List<String>): List<Pair<Char, Int>> {
            val map = linkedMapOf<Char, Int>()
            labels.forEachIndexed { idx, label ->
                val ch = label.trim().firstOrNull()?.uppercaseChar()?.let {
                    if (it.isLetter()) it else '#'
                } ?: return@forEachIndexed
                if (ch !in map) map[ch] = idx
            }
            return map.entries.map { it.key to it.value }
        }
        when (selectedTab) {
            LibraryTab.TRACKS, LibraryTab.FAVORITES -> when (sortOption) {
                TrackSortOption.TITLE -> indexLabels(activeListTracks.map { it.title })
                TrackSortOption.ARTIST -> indexLabels(activeListTracks.map { artistNames[it.artistId].orEmpty() })
                else -> emptyList()
            }
            LibraryTab.ALBUMS -> indexLabels(filteredAlbums.map { it.title })
            LibraryTab.ARTISTS -> indexLabels(filteredArtists.map { it.name })
            LibraryTab.ALBUM_ARTISTS -> indexLabels(albumArtists.map { it.first.name })
            LibraryTab.GENRES -> indexLabels(genresList.map { it.key })
            else -> emptyList()
        }
    }

    val currentItemCount = when (selectedTab) {
        LibraryTab.TRACKS, LibraryTab.FAVORITES -> activeListTracks.size
        LibraryTab.ALBUMS -> filteredAlbums.size
        LibraryTab.ARTISTS -> filteredArtists.size
        LibraryTab.ALBUM_ARTISTS -> albumArtists.size
        LibraryTab.GENRES -> genresList.size
        LibraryTab.FOLDERS -> filteredFolders.size + 1
        LibraryTab.PLAYLISTS -> filteredPlaylists.size
    }

    val showFastScroller = currentItemCount >= 8 && selectedTab != LibraryTab.FOLDERS && selectedTab != LibraryTab.PLAYLISTS

    val launchShuffle: (List<TrackEntity>) -> Unit = { queue ->
        if (queue.isNotEmpty()) {
            if (onShuffleTracks != null) {
                onShuffleTracks(queue)
            } else {
                onPlayTracks(queue.shuffled(), 0)
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 8-Tab Filter Strip (includes Album Artists)
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceCanvas),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(LibraryTab.entries) { tab ->
                val active = tab == selectedTab
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (active) colors.controlActive else colors.surfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (active) colors.controlActive else colors.divider,
                    ),
                    modifier = Modifier.clickable {
                        selectedTab = tab
                        scope.launch { listState.scrollToItem(0) }
                    },
                ) {
                    Text(
                        text = tabLabel(tab),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) colors.onControlActive else colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = colors.divider)

        // First-Run Setup Empty State (when library has zero tracks)
        if (tracks.isEmpty() && selectedTab != LibraryTab.FOLDERS && selectedTab != LibraryTab.PLAYLISTS) {
            FirstRunSetupView(
                activeDevice = activeDevice,
                isScanning = isScanning,
                onAddMusicFolder = onAddMusicFolder,
            )
            return@Column
        }

        // Per-Section Search Bar (always visible inside each section when library has items, or when toggled)
        if (showSearchBar || tracks.isNotEmpty() || folders.isNotEmpty() || playlists.isNotEmpty()) {
            OutlinedTextField(
                value = activeQuery,
                onValueChange = updateSectionQuery,
                placeholder = { Text(sectionSearchHint(selectedTab)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = if (activeQuery.isNotEmpty()) {
                    {
                        Icon(
                            imageVector = Icons.Outlined.Clear,
                            contentDescription = stringResource(R.string.cd_clear_search),
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { updateSectionQuery("") },
                        )
                    }
                } else null,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            HorizontalDivider(thickness = 1.dp, color = colors.divider)
        }

        // Section Action Strip: Shuffle All / Albums / Artists / Album Artists / Genres / Favorites + Sort / Rescan
        if (selectedTab != LibraryTab.FOLDERS && selectedTab != LibraryTab.PLAYLISTS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceRecessed)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: Shuffle control tailored to the active section
                val (shuffleLabelRes, shuffleAction, shuffleEnabled) = when (selectedTab) {
                    LibraryTab.TRACKS -> Triple(
                        R.string.action_shuffle_all,
                        { launchShuffle(filteredTracks.shuffled()) },
                        filteredTracks.isNotEmpty(),
                    )
                    LibraryTab.FAVORITES -> Triple(
                        R.string.action_shuffle_favorites,
                        { launchShuffle(favoriteTracks.shuffled()) },
                        favoriteTracks.isNotEmpty(),
                    )
                    LibraryTab.ALBUMS -> Triple(
                        R.string.action_shuffle_albums,
                        {
                            // True album shuffle: shuffle album order, keep tracks inside each album ordered
                            val queue = filteredAlbums.shuffled().flatMap { al ->
                                tracksByAlbumId[al.id].orEmpty().sortedWith(
                                    compareBy<TrackEntity> { it.discNumber ?: 1 }
                                        .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                                        .thenBy { it.title.lowercase() },
                                )
                            }
                            launchShuffle(queue)
                        },
                        filteredAlbums.isNotEmpty(),
                    )
                    LibraryTab.ARTISTS -> Triple(
                        R.string.action_shuffle_artists,
                        {
                            val queue = filteredArtists.shuffled().flatMap { ar ->
                                tracks.filter { it.artistId == ar.id }.shuffled()
                            }
                            launchShuffle(queue)
                        },
                        filteredArtists.isNotEmpty(),
                    )
                    LibraryTab.ALBUM_ARTISTS -> Triple(
                        R.string.action_shuffle_album_artists,
                        {
                            val queue = albumArtists.shuffled().flatMap { (ar, _, _) ->
                                val artistAlbums = albums.filter { it.artistId == ar.id }.shuffled()
                                artistAlbums.flatMap { al ->
                                    tracksByAlbumId[al.id].orEmpty().sortedWith(
                                        compareBy<TrackEntity> { it.discNumber ?: 1 }
                                            .thenBy { it.trackNumber ?: Int.MAX_VALUE },
                                    )
                                }
                            }
                            launchShuffle(queue)
                        },
                        albumArtists.isNotEmpty(),
                    )
                    LibraryTab.GENRES -> Triple(
                        R.string.action_shuffle_genres,
                        {
                            val queue = genresList.shuffled().flatMap { (_, gt) -> gt.shuffled() }
                            launchShuffle(queue)
                        },
                        genresList.isNotEmpty(),
                    )
                    else -> Triple(R.string.action_shuffle_all, {}, false)
                }

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (shuffleEnabled) colors.signalAmber else colors.surfaceElevated,
                    modifier = Modifier.clickable(enabled = shuffleEnabled, onClick = shuffleAction),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Shuffle,
                            contentDescription = null,
                            tint = if (shuffleEnabled) colors.onControlActive else colors.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(shuffleLabelRes),
                            style = mono.monoSm,
                            color = if (shuffleEnabled) colors.onControlActive else colors.onSurfaceVariant,
                        )
                    }
                }

                // Right: Sort controls (Tracks/Favorites) or Rescan (Album Artists)
                if (selectedTab == LibraryTab.TRACKS || selectedTab == LibraryTab.FAVORITES) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable {
                                val all = TrackSortOption.entries
                                sortOption = all[(sortOption.ordinal + 1) % all.size]
                            },
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Sort,
                                contentDescription = stringResource(R.string.cd_sort_tracks),
                                tint = colors.signalAmber,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = sortLabel(sortOption),
                                style = mono.monoSm,
                                color = colors.onSurface,
                            )
                        }
                        Text(
                            text = if (sortAscending) "↑" else "↓",
                            style = mono.monoSm,
                            color = colors.signalAmber,
                            modifier = Modifier.clickable { sortAscending = !sortAscending },
                        )
                    }
                } else if (selectedTab == LibraryTab.ALBUM_ARTISTS && onRescanFolders != null && folders.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(enabled = !isScanning, onClick = onRescanFolders),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.action_rescan),
                            tint = colors.phosphorMint,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.action_rescan),
                            style = mono.monoSm,
                            color = colors.phosphorMint,
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = colors.divider)
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = if (showFastScroller) 38.dp else 16.dp,
                    top = 12.dp,
                    bottom = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (selectedTab) {
                    LibraryTab.TRACKS, LibraryTab.FAVORITES -> {
                        if (activeListTracks.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.library_empty_tab),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(activeListTracks, key = { it.id }) { track ->
                                TrackRowCard(
                                    track = track,
                                    artistName = artistNames[track.artistId].orEmpty(),
                                    isCurrent = track.id == currentTrackId,
                                    onClick = {
                                        val idx = activeListTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                                        onPlayTracks(activeListTracks, idx)
                                    },
                                    onToggleFavorite = { onToggleFavorite(track) },
                                    onOpenMenu = { onOpenTrackMenu(track) },
                                )
                            }
                        }
                    }

                    LibraryTab.ALBUMS -> {
                        if (filteredAlbums.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.library_empty_tab),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(filteredAlbums, key = { it.id }) { album ->
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.divider),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenAlbum(album) },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        ArtworkThumbnail(
                                            artUri = album.artUri ?: tracksByAlbumId[album.id]?.firstOrNull {
                                                !it.artUri.isNullOrBlank()
                                            }?.artUri,
                                            size = 48.dp,
                                            fallbackTrackUri = tracksByAlbumId[album.id]?.firstOrNull()?.uri,
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = album.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = colors.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = artistNames[album.artistId].orEmpty(),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                        Text(
                                            text = stringResource(
                                                R.string.count_tracks_format,
                                                tracksByAlbumId[album.id]?.size ?: album.trackCount,
                                            ),
                                            style = mono.monoSm,
                                            color = colors.onSurfaceVariant,
                                        )
                                        if (onOpenAlbumMenu != null) {
                                            Icon(
                                                imageVector = Icons.Outlined.MoreVert,
                                                contentDescription = stringResource(R.string.cd_album_options),
                                                tint = colors.onSurfaceVariant,
                                                modifier = Modifier
                                                    .size(20.dp)
                                                    .clickable { onOpenAlbumMenu(album) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    LibraryTab.ARTISTS -> {
                        if (filteredArtists.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.library_empty_tab),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(filteredArtists, key = { it.id }) { artist ->
                                val liveTrackCount = tracks.count { it.artistId == artist.id }
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.divider),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenArtist(artist) },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = artist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = stringResource(
                                                R.string.count_tracks_format,
                                                liveTrackCount.takeIf { it > 0 } ?: artist.trackCount,
                                            ),
                                            style = mono.monoSm,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    LibraryTab.ALBUM_ARTISTS -> {
                        if (albumArtists.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.library_empty_tab),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(albumArtists, key = { it.first.id }) { (artist, albumCount, trackCount) ->
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.divider),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenArtist(artist) },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = artist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = stringResource(
                                                R.string.detail_artist_counts_format,
                                                albumCount,
                                                trackCount,
                                            ),
                                            style = mono.monoSm,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    LibraryTab.GENRES -> {
                        if (genresList.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.library_empty_tab),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(genresList, key = { it.key }) { (genre, genreTracks) ->
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.divider),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenGenre(genre) },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = genre,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            text = stringResource(R.string.count_tracks_format, genreTracks.size),
                                            style = mono.monoSm,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    LibraryTab.FOLDERS -> {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = onAddMusicFolder,
                                    enabled = !isScanning,
                                    shape = RoundedCornerShape(4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.signalAmber,
                                        contentColor = colors.onControlActive,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isScanning) {
                                            stringResource(R.string.action_scanning_folder)
                                        } else {
                                            stringResource(R.string.action_add_music_folder)
                                        },
                                        maxLines = 1,
                                    )
                                }
                                if (onRescanFolders != null && folders.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = onRescanFolders,
                                        enabled = !isScanning,
                                        shape = RoundedCornerShape(4.dp),
                                    ) {
                                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.action_rescan_all), modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                        items(filteredFolders, key = { it.id }) { folder ->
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
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = folder.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = stringResource(R.string.count_tracks_format, folder.trackCount),
                                        style = mono.monoSm,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    LibraryTab.PLAYLISTS -> {
                        if (filteredPlaylists.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.playlists_empty_message),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(filteredPlaylists, key = { it.id }) { playlist ->
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.divider),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenPlaylist(playlist) },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = playlist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            text = if (playlist.isSmart) {
                                                stringResource(R.string.badge_smart_playlist)
                                            } else {
                                                stringResource(R.string.badge_manual_playlist)
                                            },
                                            style = mono.monoSm,
                                            color = if (playlist.isSmart) colors.phosphorMint else colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Draggable Fast-Scroll Scrubber Rail + Floating Bubble
            if (showFastScroller) {
                FastScrollRail(
                    indexKeys = fastScrollKeys,
                    itemCount = currentItemCount,
                    onJumpToIndex = { idx ->
                        scope.launch {
                            listState.scrollToItem(idx.coerceIn(0, (currentItemCount - 1).coerceAtLeast(0)))
                        }
                    },
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }
    }
}

@Composable
private fun FastScrollRail(
    indexKeys: List<Pair<Char, Int>>,
    itemCount: Int,
    onJumpToIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    var activeBubble by remember { mutableStateOf<String?>(null) }
    var railHeightPx by remember { mutableIntStateOf(1) }

    fun handleFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (indexKeys.size >= 2) {
            val pos = (clamped * (indexKeys.size - 1)).toInt().coerceIn(0, indexKeys.lastIndex)
            val (letter, idx) = indexKeys[pos]
            activeBubble = letter.toString()
            onJumpToIndex(idx)
        } else {
            val idx = (clamped * (itemCount - 1).coerceAtLeast(0)).toInt()
            val pct = (clamped * 100).toInt()
            activeBubble = "$pct%"
            onJumpToIndex(idx)
        }
    }

    Row(
        modifier = modifier
            .fillMaxHeight()
            .padding(end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val bubbleText = activeBubble
        if (bubbleText != null) {
            Surface(
                shape = CircleShape,
                color = colors.signalAmber,
                shadowElevation = 6.dp,
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = bubbleText,
                        style = mono.monoMd.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                        color = colors.onControlActive,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxHeight()
                .width(28.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceRecessed.copy(alpha = 0.85f))
                .border(1.dp, colors.divider, RoundedCornerShape(14.dp))
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowUp,
                contentDescription = stringResource(R.string.cd_jump_top),
                tint = colors.signalAmber,
                modifier = Modifier
                    .size(20.dp)
                    .clickable { onJumpToIndex(0) },
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { railHeightPx = it.height.coerceAtLeast(1) }
                    .pointerInput(indexKeys, itemCount) {
                        detectTapGestures { offset ->
                            handleFraction(offset.y / railHeightPx.toFloat())
                            activeBubble = null
                        }
                    }
                    .pointerInput(indexKeys, itemCount) {
                        detectVerticalDragGestures(
                            onDragStart = { offset ->
                                handleFraction(offset.y / railHeightPx.toFloat())
                            },
                            onVerticalDrag = { change, _ ->
                                change.consume()
                                handleFraction(change.position.y / railHeightPx.toFloat())
                            },
                            onDragEnd = { activeBubble = null },
                            onDragCancel = { activeBubble = null },
                        )
                    },
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (indexKeys.size >= 2) {
                    val maxDisplayed = 16
                    val displayed = if (indexKeys.size <= maxDisplayed) {
                        indexKeys
                    } else {
                        List(maxDisplayed) { i ->
                            indexKeys[(i * (indexKeys.size - 1)) / (maxDisplayed - 1)]
                        }
                    }
                    displayed.forEach { (letter, _) ->
                        val isActive = activeBubble == letter.toString()
                        Text(
                            text = letter.toString(),
                            style = mono.monoSm.copy(
                                fontSize = 9.sp,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            ),
                            color = if (isActive) colors.signalAmber else colors.onSurfaceVariant,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .fillMaxHeight(0.6f)
                            .clip(RoundedCornerShape(2.dp))
                            .background(colors.signalAmber.copy(alpha = 0.6f)),
                    )
                }
            }

            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = stringResource(R.string.cd_jump_bottom),
                tint = colors.signalAmber,
                modifier = Modifier
                    .size(20.dp)
                    .clickable { onJumpToIndex((itemCount - 1).coerceAtLeast(0)) },
            )
        }
    }
}

@Composable
private fun FirstRunSetupView(
    activeDevice: DacDevice?,
    isScanning: Boolean,
    onAddMusicFolder: () -> Unit,
) {
    val colors = LocalAuraColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.divider),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.setup_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.onSurface,
                )
                Text(
                    text = stringResource(R.string.setup_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Button(
                    onClick = onAddMusicFolder,
                    enabled = !isScanning,
                    shape = RoundedCornerShape(4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.signalAmber,
                        contentColor = colors.onControlActive,
                    ),
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = if (isScanning) {
                            stringResource(R.string.action_scanning_folder)
                        } else {
                            stringResource(R.string.action_add_music_folder)
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(4.dp),
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.divider),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                StatusCheckRow(
                    label = stringResource(R.string.telemetry_uac2_label),
                    value = NativeUac2Bridge.engineBanner(),
                    active = NativeUac2Bridge.isNativeLoaded,
                )
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                StatusCheckRow(
                    label = stringResource(R.string.telemetry_output_label),
                    value = activeDevice?.name ?: stringResource(R.string.telemetry_output_none),
                    active = activeDevice?.type == OutputType.USB_DAC,
                )
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                StatusCheckRow(
                    label = stringResource(R.string.telemetry_wear_label),
                    value = stringResource(R.string.telemetry_wear_standby),
                    active = false,
                )
            }
        }
    }
}

@Composable
private fun StatusCheckRow(label: String, value: String, active: Boolean) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceRecessed)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (active) colors.phosphorMint else colors.onSurfaceVariant),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        Text(
            text = value,
            style = mono.monoSm,
            color = if (active) colors.phosphorMint else colors.onSurface,
        )
    }
}

@Composable
private fun TrackRowCard(
    track: TrackEntity,
    artistName: String,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val codec = track.codec ?: stringResource(R.string.track_unknown_codec)
    val rate = track.sampleRateHz ?: 44_100

    Surface(
        shape = RoundedCornerShape(4.dp),
        color = if (isCurrent) colors.surfaceRecessed else colors.surfaceElevated,
        border = BorderStroke(1.dp, if (isCurrent) colors.signalAmber else colors.divider),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtworkThumbnail(artUri = track.artUri, size = 40.dp, fallbackTrackUri = track.uri)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isCurrent) colors.signalAmber else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (artistName.isNotBlank()) {
                    Text(
                        text = artistName,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = stringResource(R.string.track_meta_format, codec, rate),
                style = mono.monoSm,
                color = colors.onSurfaceVariant,
            )
            Icon(
                imageVector = if (track.isFavorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = stringResource(R.string.cd_toggle_favorite),
                tint = if (track.isFavorite) colors.signalAmber else colors.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .clickable(onClick = onToggleFavorite),
            )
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
private fun tabLabel(tab: LibraryTab): String = when (tab) {
    LibraryTab.TRACKS -> stringResource(R.string.filter_tracks)
    LibraryTab.ALBUMS -> stringResource(R.string.filter_albums)
    LibraryTab.ARTISTS -> stringResource(R.string.filter_artists)
    LibraryTab.ALBUM_ARTISTS -> stringResource(R.string.filter_album_artists)
    LibraryTab.GENRES -> stringResource(R.string.filter_genres)
    LibraryTab.FOLDERS -> stringResource(R.string.filter_folders)
    LibraryTab.FAVORITES -> stringResource(R.string.filter_favorites)
    LibraryTab.PLAYLISTS -> stringResource(R.string.filter_playlists)
}

@Composable
private fun sectionSearchHint(tab: LibraryTab): String = when (tab) {
    LibraryTab.TRACKS -> stringResource(R.string.search_tracks_hint)
    LibraryTab.ALBUMS -> stringResource(R.string.search_albums_hint)
    LibraryTab.ARTISTS -> stringResource(R.string.search_artists_hint)
    LibraryTab.ALBUM_ARTISTS -> stringResource(R.string.search_album_artists_hint)
    LibraryTab.GENRES -> stringResource(R.string.search_genres_hint)
    LibraryTab.FOLDERS -> stringResource(R.string.search_folders_hint)
    LibraryTab.FAVORITES -> stringResource(R.string.search_favorites_hint)
    LibraryTab.PLAYLISTS -> stringResource(R.string.search_playlists_hint)
}

@Composable
private fun sortLabel(option: TrackSortOption): String = when (option) {
    TrackSortOption.TITLE -> stringResource(R.string.sort_title)
    TrackSortOption.ARTIST -> stringResource(R.string.sort_artist)
    TrackSortOption.ADDED_AT -> stringResource(R.string.sort_date_added)
    TrackSortOption.SAMPLE_RATE -> stringResource(R.string.sort_sample_rate)
    TrackSortOption.PLAY_COUNT -> stringResource(R.string.sort_play_count)
}
