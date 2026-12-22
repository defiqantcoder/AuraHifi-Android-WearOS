package com.vibeplay.core.database

import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.ArtistEntity
import com.vibeplay.core.database.entity.LibraryFolderEntity
import com.vibeplay.core.database.entity.PlayHistoryEntity
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.Album
import com.vibeplay.core.model.Artist
import com.vibeplay.core.model.LibraryFolder
import com.vibeplay.core.model.OutputTransportMode
import com.vibeplay.core.model.PlayHistoryEntry
import com.vibeplay.core.model.Playlist
import com.vibeplay.core.model.Track

fun TrackEntity.toDomain(
    artistName: String = "",
    albumTitle: String = "",
): Track = Track(
    id = id,
    uri = uri,
    title = title,
    artistId = artistId,
    artistName = artistName,
    albumId = albumId,
    albumTitle = albumTitle,
    genre = genre,
    year = year,
    trackNumber = trackNumber,
    discNumber = discNumber,
    durationMs = durationMs,
    sampleRateHz = sampleRateHz,
    bitDepth = bitDepth,
    codec = codec,
    bitrateKbps = bitrateKbps,
    channels = channels,
    isDsd = isDsd,
    isAtmos = isAtmos,
    artUri = artUri,
    bpm = bpm,
    danceability = danceability,
    energy = energy,
    musicalKey = musicalKey,
    musicalScale = musicalScale,
    camelotKey = camelotKey,
    replayGainTrackDb = replayGainTrackDb,
    isFavorite = isFavorite,
    playCount = playCount,
    lastPlayedAtMs = lastPlayedAtMs,
    addedAtMs = addedAtMs,
)

fun ArtistEntity.toDomain(): Artist = Artist(
    id = id,
    name = name,
    sortName = sortName,
    albumCount = albumCount,
    trackCount = trackCount,
)

fun AlbumEntity.toDomain(artistName: String = ""): Album = Album(
    id = id,
    title = title,
    artistId = artistId,
    artistName = artistName,
    year = year,
    artUri = artUri,
    trackCount = trackCount,
)

fun PlaylistEntity.toDomain(trackCount: Int = 0): Playlist = Playlist(
    id = id,
    name = name,
    isSmart = isSmart,
    ruleJson = ruleJson,
    naturalQuery = naturalQuery,
    trackCount = trackCount,
    updatedAtMs = updatedAtMs,
)

fun LibraryFolderEntity.toDomain(): LibraryFolder = LibraryFolder(
    id = id,
    treeUri = treeUri,
    displayName = displayName,
    watchEnabled = watchEnabled,
    trackCount = trackCount,
    lastScannedAtMs = lastScannedAtMs,
)

fun PlayHistoryEntity.toDomain(): PlayHistoryEntry = PlayHistoryEntry(
    id = id,
    trackId = trackId,
    timestampMs = timestampMs,
    durationPlayedMs = durationPlayedMs,
    completed = completed,
    outputDeviceName = outputDeviceName,
    transportMode = runCatching { OutputTransportMode.valueOf(transportMode) }
        .getOrDefault(OutputTransportMode.FALLBACK_AAUDIO),
)
