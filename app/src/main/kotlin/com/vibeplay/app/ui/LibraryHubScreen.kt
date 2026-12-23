package com.vibeplay.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.audio.DacDevice
import com.vibeplay.core.audio.NativeUac2Bridge
import com.vibeplay.core.audio.OutputType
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
    onPlayTracks: (List<TrackEntity>, Int) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onOpenAlbum: (AlbumEntity) -> Unit,
    onOpenArtist: (ArtistEntity) -> Unit,
    onOpenGenre: (String) -> Unit,
    onOpenPlaylist: (PlaylistEntity) -> Unit,
    onOpenTrackMenu: (TrackEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var selectedTab by rememberSaveable { mutableStateOf(LibraryTab.TRACKS) }
    var sortOption by rememberSaveable { mutableStateOf(TrackSortOption.TITLE) }
    var sortAscending by rememberSaveable { mutableStateOf(true) }

    val artistNames = artists.associateBy({ it.id }, { it.name })
    val albumNames = albums.associateBy({ it.id }, { it.title })

    val filteredTracks = tracks.filter { t ->
        if (searchQuery.isBlank()) true
        else {
            val q = searchQuery.trim().lowercase()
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

    val favoriteTracks = filteredTracks.filter { it.isFavorite }
    val genresMap = filteredTracks
        .groupBy { it.genre.ifBlank { "Uncategorized" } }
        .toSortedMap(String.CASE_INSENSITIVE_ORDER)

    Column(modifier = modifier.fillMaxSize()) {
        // 7-Tab Filter Strip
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
                    modifier = Modifier.clickable { selectedTab = tab },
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

        // Optional Instant Global Search Bar
        if (showSearchBar) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            HorizontalDivider(thickness = 1.dp, color = colors.divider)
        }

        // First-Run Setup Empty State (when library has zero tracks)
        if (tracks.isEmpty() && selectedTab != LibraryTab.FOLDERS && selectedTab != LibraryTab.PLAYLISTS) {
            FirstRunSetupView(
                activeDevice = activeDevice,
                isScanning = isScanning,
                onAddMusicFolder = onAddMusicFolder,
            )
            return@Column
        }

        // Sort Control Strip for Track Lists
        if (selectedTab == LibraryTab.TRACKS || selectedTab == LibraryTab.FAVORITES) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceRecessed)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                        text = stringResource(R.string.sort_label_format, sortLabel(sortOption)),
                        style = mono.monoSm,
                        color = colors.onSurface,
                    )
                }
                Text(
                    text = if (sortAscending) {
                        stringResource(R.string.sort_asc)
                    } else {
                        stringResource(R.string.sort_desc)
                    },
                    style = mono.monoSm,
                    color = colors.signalAmber,
                    modifier = Modifier.clickable { sortAscending = !sortAscending },
                )
            }
            HorizontalDivider(thickness = 1.dp, color = colors.divider)
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val activeListTracks = if (selectedTab == LibraryTab.FAVORITES) favoriteTracks else filteredTracks
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = if (selectedTab == LibraryTab.TRACKS) 28.dp else 16.dp,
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
                        val filteredAlbums = albums.filter {
                            searchQuery.isBlank() || it.title.contains(searchQuery, ignoreCase = true)
                        }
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
                                        artUri = album.artUri ?: tracks.firstOrNull {
                                            it.albumId == album.id && !it.artUri.isNullOrBlank()
                                        }?.artUri,
                                        size = 48.dp,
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
                                        text = stringResource(R.string.count_tracks_format, album.trackCount),
                                        style = mono.monoSm,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    LibraryTab.ARTISTS -> {
                        val filteredArtists = artists.filter {
                            searchQuery.isBlank() || it.name.contains(searchQuery, ignoreCase = true)
                        }
                        items(filteredArtists, key = { it.id }) { artist ->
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
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = stringResource(R.string.count_tracks_format, artist.trackCount),
                                        style = mono.monoSm,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    LibraryTab.GENRES -> {
                        items(genresMap.entries.toList(), key = { it.key }) { (genre, genreTracks) ->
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

                    LibraryTab.FOLDERS -> {
                        item {
                            Button(
                                onClick = onAddMusicFolder,
                                enabled = !isScanning,
                                shape = RoundedCornerShape(4.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.signalAmber,
                                    contentColor = colors.onControlActive,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isScanning) {
                                        stringResource(R.string.action_scanning_folder)
                                    } else {
                                        stringResource(R.string.action_add_music_folder)
                                    },
                                )
                            }
                        }
                        items(folders, key = { it.id }) { folder ->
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
                        if (playlists.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.playlists_empty_message),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(playlists, key = { it.id }) { playlist ->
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

            // Fast-scroll alphabet index rail on Tracks tab
            if (selectedTab == LibraryTab.TRACKS && sortOption == TrackSortOption.TITLE && activeListTracks.size >= 12) {
                val letters = activeListTracks
                    .mapNotNull { it.title.firstOrNull()?.uppercaseChar()?.takeIf { c -> c.isLetter() } }
                    .distinct()
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .padding(end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    letters.forEach { letter ->
                        Text(
                            text = letter.toString(),
                            style = mono.monoSm,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier
                                .clickable {
                                    val target = activeListTracks.indexOfFirst {
                                        it.title.firstOrNull()?.uppercaseChar() == letter
                                    }
                                    if (target >= 0) {
                                        scope.launch { listState.animateScrollToItem(target) }
                                    }
                                }
                                .padding(horizontal = 4.dp),
                        )
                    }
                }
            }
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
    val mono = LocalAuraMono.current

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

        // System Readiness Checklist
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
            ArtworkThumbnail(artUri = track.artUri, size = 40.dp)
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
    LibraryTab.GENRES -> stringResource(R.string.filter_genres)
    LibraryTab.FOLDERS -> stringResource(R.string.filter_folders)
    LibraryTab.FAVORITES -> stringResource(R.string.filter_favorites)
    LibraryTab.PLAYLISTS -> stringResource(R.string.filter_playlists)
}

@Composable
private fun sortLabel(option: TrackSortOption): String = when (option) {
    TrackSortOption.TITLE -> stringResource(R.string.sort_title)
    TrackSortOption.ARTIST -> stringResource(R.string.sort_artist)
    TrackSortOption.ADDED_AT -> stringResource(R.string.sort_date_added)
    TrackSortOption.SAMPLE_RATE -> stringResource(R.string.sort_sample_rate)
    TrackSortOption.PLAY_COUNT -> stringResource(R.string.sort_play_count)
}
