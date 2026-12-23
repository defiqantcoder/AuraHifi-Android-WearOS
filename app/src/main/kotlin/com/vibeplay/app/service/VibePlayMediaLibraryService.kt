package com.vibeplay.app.service

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.vibeplay.app.MainActivity
import com.vibeplay.app.R
import com.vibeplay.app.VibePlayAppGraph
import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.ArtistEntity
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.database.entity.TrackEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Media3 [MediaLibraryService] backing background playback, lock-screen transport controls,
 * Android Auto browse tree, and Wear OS remote media browsing directly from Room.
 */
@OptIn(UnstableApi::class)
class VibePlayMediaLibraryService : MediaLibraryService() {

    object BrowseIds {
        const val ROOT = "ROOT"
        const val TRACKS = "TRACKS"
        const val ALBUMS = "ALBUMS"
        const val ARTISTS = "ARTISTS"
        const val PLAYLISTS = "PLAYLISTS"
        const val FAVORITES = "FAVORITES"

        const val ALBUM_PREFIX = "ALBUM:"
        const val ARTIST_PREFIX = "ARTIST:"
        const val PLAYLIST_PREFIX = "PLAYLIST:"
        const val TRACK_PREFIX = "TRACK:"
    }

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "vibeplay_media_playback"
        private const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var graph: VibePlayAppGraph
    private var mediaLibrarySession: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        graph = VibePlayAppGraph.getInstance(applicationContext)
        graph.dacMonitor.startMonitoring()

        serviceScope.launch {
            graph.restorePersistedQueue()
        }

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(NOTIFICATION_CHANNEL_ID)
            .setChannelName(R.string.notification_channel_playback)
            .build().apply {
                setSmallIcon(R.drawable.ic_aura_notif)
            }
        setMediaNotificationProvider(notificationProvider)

        val sessionActivityIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val sessionPendingIntent = PendingIntent.getActivity(
            this,
            0,
            sessionActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val queueAwarePlayer = QueueForwardingPlayer(graph.audioEngine.player)
        mediaLibrarySession = MediaLibrarySession.Builder(this, queueAwarePlayer, LibrarySessionCallback())
            .setSessionActivity(sessionPendingIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!graph.audioEngine.isPlaying.value) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private inner class QueueForwardingPlayer(
        player: Player,
    ) : ForwardingPlayer(player) {

        override fun hasNextMediaItem(): Boolean =
            super.hasNextMediaItem() || graph.queueManager.state.value.nextTrackId != null

        override fun hasPreviousMediaItem(): Boolean =
            super.hasPreviousMediaItem() || graph.queueManager.state.value.trackIds.isNotEmpty()

        override fun getAvailableCommands(): Player.Commands {
            val base = super.getAvailableCommands()
            val builder = base.buildUpon()
                .add(Player.COMMAND_PLAY_PAUSE)
                .add(Player.COMMAND_STOP)
                .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                .add(Player.COMMAND_GET_METADATA)
                .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            if (graph.queueManager.state.value.trackIds.isNotEmpty()) {
                builder
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            }
            return builder.build()
        }

        override fun getMediaMetadata(): MediaMetadata {
            val current = super.getMediaMetadata()
            if (!current.title.isNullOrBlank()) return current
            val qId = graph.queueManager.state.value.currentTrackId ?: return current
            val cachedTrack = graph.audioEngine.player.currentMediaItem?.mediaMetadata
            return if (cachedTrack != null && !cachedTrack.title.isNullOrBlank()) {
                cachedTrack
            } else {
                MediaMetadata.Builder().setTitle(qId).build()
            }
        }

        override fun seekToNext() {
            serviceScope.launch {
                graph.playNextInQueue()
            }
        }

        override fun seekToNextMediaItem() {
            serviceScope.launch {
                graph.playNextInQueue()
            }
        }

        override fun seekToPrevious() {
            if (currentPosition > PREVIOUS_RESTART_THRESHOLD_MS) {
                seekTo(0L)
            } else {
                serviceScope.launch {
                    graph.playPreviousInQueue()
                }
            }
        }

        override fun seekToPreviousMediaItem() {
            serviceScope.launch {
                graph.playPreviousInQueue()
            }
        }
    }

    private inner class LibrarySessionCallback : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = serviceScope.future {
            val root = buildBrowsableNode(
                mediaId = BrowseIds.ROOT,
                title = getString(R.string.browse_root_title),
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            )
            LibraryResult.ofItem(root, params)
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
            val items: List<MediaItem> = when {
                parentId == BrowseIds.ROOT -> listOf(
                    buildBrowsableNode(
                        BrowseIds.TRACKS,
                        getString(R.string.browse_tracks_title),
                        MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
                    ),
                    buildBrowsableNode(
                        BrowseIds.ALBUMS,
                        getString(R.string.browse_albums_title),
                        MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
                    ),
                    buildBrowsableNode(
                        BrowseIds.ARTISTS,
                        getString(R.string.browse_artists_title),
                        MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS,
                    ),
                    buildBrowsableNode(
                        BrowseIds.PLAYLISTS,
                        getString(R.string.browse_playlists_title),
                        MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                    ),
                    buildBrowsableNode(
                        BrowseIds.FAVORITES,
                        getString(R.string.browse_favorites_title),
                        MediaMetadata.MEDIA_TYPE_PLAYLIST,
                    ),
                )

                parentId == BrowseIds.TRACKS -> {
                    loadTrackMediaItems(graph.database.libraryDao().getAllTracksOnce())
                }

                parentId == BrowseIds.FAVORITES -> {
                    loadTrackMediaItems(graph.database.libraryDao().getFavoriteTracksOnce())
                }

                parentId == BrowseIds.ALBUMS -> {
                    val dao = graph.database.libraryDao()
                    val artistsById = dao.getAllArtistsOnce().associateBy { it.id }
                    dao.getAllAlbumsOnce().map { album ->
                        album.toBrowsableMediaItem(artistsById[album.artistId]?.name.orEmpty())
                    }
                }

                parentId == BrowseIds.ARTISTS -> {
                    graph.database.libraryDao().getAllArtistsOnce().map { artist ->
                        artist.toBrowsableMediaItem()
                    }
                }

                parentId == BrowseIds.PLAYLISTS -> {
                    graph.database.playlistDao().getAllPlaylistsOnce().map { playlist ->
                        playlist.toBrowsableMediaItem()
                    }
                }

                parentId.startsWith(BrowseIds.ALBUM_PREFIX) -> {
                    val albumId = parentId.removePrefix(BrowseIds.ALBUM_PREFIX)
                    loadTrackMediaItems(graph.database.libraryDao().getTracksByAlbumOnce(albumId))
                }

                parentId.startsWith(BrowseIds.ARTIST_PREFIX) -> {
                    val artistId = parentId.removePrefix(BrowseIds.ARTIST_PREFIX)
                    loadTrackMediaItems(graph.database.libraryDao().getTracksByArtistOnce(artistId))
                }

                parentId.startsWith(BrowseIds.PLAYLIST_PREFIX) -> {
                    val playlistId = parentId.removePrefix(BrowseIds.PLAYLIST_PREFIX)
                    val playlistDao = graph.database.playlistDao()
                    val libraryDao = graph.database.libraryDao()
                    val playlist = playlistDao.getPlaylistById(playlistId)
                    val trackEntities = if (playlist?.isSmart == true && !playlist.naturalQuery.isNullOrBlank()) {
                        val parsed = graph.smartPlaylistEngine.parseNaturalLanguage(playlist.naturalQuery!!)
                        val ids = graph.smartPlaylistEngine.execute(parsed)
                        if (ids.isEmpty()) {
                            emptyList()
                        } else {
                            val byId = libraryDao.getTracksByIds(ids).associateBy { it.id }
                            ids.mapNotNull { byId[it] }
                        }
                    } else {
                        playlistDao.getPlaylistTracksOnce(playlistId)
                    }
                    loadTrackMediaItems(trackEntities)
                }

                else -> return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }

            val paged = paginate(items, page, pageSize)
            LibraryResult.ofItemList(ImmutableList.copyOf(paged), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = serviceScope.future {
            val resolved = resolveMediaItemById(mediaId)
            if (resolved != null) {
                LibraryResult.ofItem(resolved, null)
            } else {
                LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = serviceScope.future {
            resolveIncomingMediaItems(mediaItems)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceScope.future {
            val resolved = resolveIncomingMediaItems(mediaItems)
            val trackIds = resolved.map { stripTrackPrefix(it.mediaId) }
            val safeStart = if (resolved.isEmpty()) 0 else startIndex.coerceIn(0, resolved.lastIndex)
            if (trackIds.isNotEmpty()) {
                graph.queueManager.setQueue(trackIds, safeStart)
            }
            MediaSession.MediaItemsWithStartPosition(resolved, safeStart, startPositionMs)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = serviceScope.future {
            val matches = searchTracks(query)
            session.notifySearchResultChanged(browser, query, matches.size, params)
            LibraryResult.ofVoid(params)
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
            val matches = searchTracks(query)
            val paged = paginate(matches, page, pageSize)
            LibraryResult.ofItemList(ImmutableList.copyOf(paged), params)
        }
    }

    private suspend fun searchTracks(query: String): List<MediaItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val dao = graph.database.libraryDao()
        val artistsById = dao.getAllArtistsOnce().associateBy { it.id }
        val albumsById = dao.getAllAlbumsOnce().associateBy { it.id }
        val matching = dao.getAllTracksOnce().filter { track ->
            val artist = artistsById[track.artistId]?.name.orEmpty()
            val album = albumsById[track.albumId]?.title.orEmpty()
            track.title.contains(trimmed, ignoreCase = true) ||
                artist.contains(trimmed, ignoreCase = true) ||
                album.contains(trimmed, ignoreCase = true)
        }
        return matching.map { track ->
            track.toPlayableMediaItem(
                artistName = artistsById[track.artistId]?.name.orEmpty(),
                albumTitle = albumsById[track.albumId]?.title.orEmpty(),
            )
        }
    }

    private suspend fun resolveIncomingMediaItems(items: List<MediaItem>): List<MediaItem> {
        val dao = graph.database.libraryDao()
        val artistsById = dao.getAllArtistsOnce().associateBy { it.id }
        val albumsById = dao.getAllAlbumsOnce().associateBy { it.id }
        return items.mapNotNull { item ->
            val rawId = stripTrackPrefix(item.mediaId)
            val entity = dao.getTrackById(rawId)
            if (entity != null) {
                entity.toPlayableMediaItem(
                    artistName = artistsById[entity.artistId]?.name.orEmpty(),
                    albumTitle = albumsById[entity.albumId]?.title.orEmpty(),
                )
            } else if (item.localConfiguration != null) {
                item
            } else {
                null
            }
        }
    }

    private suspend fun resolveMediaItemById(mediaId: String): MediaItem? {
        val dao = graph.database.libraryDao()
        return when {
            mediaId == BrowseIds.ROOT -> buildBrowsableNode(
                BrowseIds.ROOT,
                getString(R.string.browse_root_title),
                MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            )
            mediaId == BrowseIds.TRACKS -> buildBrowsableNode(
                BrowseIds.TRACKS,
                getString(R.string.browse_tracks_title),
                MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            )
            mediaId == BrowseIds.ALBUMS -> buildBrowsableNode(
                BrowseIds.ALBUMS,
                getString(R.string.browse_albums_title),
                MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
            )
            mediaId == BrowseIds.ARTISTS -> buildBrowsableNode(
                BrowseIds.ARTISTS,
                getString(R.string.browse_artists_title),
                MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS,
            )
            mediaId == BrowseIds.PLAYLISTS -> buildBrowsableNode(
                BrowseIds.PLAYLISTS,
                getString(R.string.browse_playlists_title),
                MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
            )
            mediaId == BrowseIds.FAVORITES -> buildBrowsableNode(
                BrowseIds.FAVORITES,
                getString(R.string.browse_favorites_title),
                MediaMetadata.MEDIA_TYPE_PLAYLIST,
            )
            else -> {
                val trackId = stripTrackPrefix(mediaId)
                val entity = dao.getTrackById(trackId) ?: return null
                val artistName = dao.getAllArtistsOnce().firstOrNull { it.id == entity.artistId }?.name.orEmpty()
                val albumTitle = dao.getAllAlbumsOnce().firstOrNull { it.id == entity.albumId }?.title.orEmpty()
                entity.toPlayableMediaItem(artistName, albumTitle)
            }
        }
    }

    private suspend fun loadTrackMediaItems(entities: List<TrackEntity>): List<MediaItem> {
        if (entities.isEmpty()) return emptyList()
        val dao = graph.database.libraryDao()
        val artistsById = dao.getAllArtistsOnce().associateBy { it.id }
        val albumsById = dao.getAllAlbumsOnce().associateBy { it.id }
        return entities.map { track ->
            track.toPlayableMediaItem(
                artistName = artistsById[track.artistId]?.name.orEmpty(),
                albumTitle = albumsById[track.albumId]?.title.orEmpty(),
            )
        }
    }

    private fun buildBrowsableNode(
        mediaId: String,
        title: String,
        mediaType: Int,
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun TrackEntity.toPlayableMediaItem(
        artistName: String,
        albumTitle: String,
    ): MediaItem {
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artistName)
            .setAlbumTitle(albumTitle)
            .setTrackNumber(trackNumber)
            .setDiscNumber(discNumber)
            .setRecordingYear(year)
            .setGenre(genre)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        artUri?.takeIf { it.isNotBlank() }?.let { metadataBuilder.setArtworkUri(Uri.parse(it)) }

        return MediaItem.Builder()
            .setMediaId("${BrowseIds.TRACK_PREFIX}$id")
            .setUri(Uri.parse(uri))
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun AlbumEntity.toBrowsableMediaItem(artistName: String): MediaItem {
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artistName)
            .setAlbumTitle(title)
            .setRecordingYear(year)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)
        artUri?.takeIf { it.isNotBlank() }?.let { metadataBuilder.setArtworkUri(Uri.parse(it)) }

        return MediaItem.Builder()
            .setMediaId("${BrowseIds.ALBUM_PREFIX}$id")
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun ArtistEntity.toBrowsableMediaItem(): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(name)
            .setArtist(name)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_ARTIST)
            .build()
        return MediaItem.Builder()
            .setMediaId("${BrowseIds.ARTIST_PREFIX}$id")
            .setMediaMetadata(metadata)
            .build()
    }

    private fun PlaylistEntity.toBrowsableMediaItem(): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(name)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
            .build()
        return MediaItem.Builder()
            .setMediaId("${BrowseIds.PLAYLIST_PREFIX}$id")
            .setMediaMetadata(metadata)
            .build()
    }

    private fun stripTrackPrefix(mediaId: String): String =
        mediaId.removePrefix(BrowseIds.TRACK_PREFIX)

    private fun <T> paginate(items: List<T>, page: Int, pageSize: Int): List<T> {
        if (items.isEmpty() || page < 0 || pageSize <= 0) return emptyList()
        val fromIndex = (page.toLong() * pageSize.toLong()).coerceAtMost(items.size.toLong()).toInt()
        if (fromIndex >= items.size) return emptyList()
        val toIndex = (fromIndex.toLong() + pageSize.toLong()).coerceAtMost(items.size.toLong()).toInt()
        return items.subList(fromIndex, toIndex)
    }

    private fun <T> CoroutineScope.future(block: suspend () -> T): ListenableFuture<T> {
        val settable = SettableFuture.create<T>()
        launch {
            try {
                settable.set(block())
            } catch (t: Throwable) {
                settable.setException(t)
            }
        }
        return settable
    }
}
