package com.donnydon.musimax

import com.donnydon.musimax.data.db.TrackEntity

private var nextId = 1L

fun track(
    title: String, artist: String = "", album: String = "", albumArtist: String = "", path: String = "$title.mp3",
    trackNo: Int = 0, discNo: Int = 0, year: Int = 0, genre: String = "", compilation: Boolean = false,
    trackGain: Float? = null, trackPeak: Float? = null, albumGain: Float? = null, albumPeak: Float? = null, addedAt: Long = 0,
) = TrackEntity(
    id = nextId++, uri = path, folderId = 1, path = path, size = 1, modified = 1, fingerprint = path,
    title = title, artist = artist, album = album, albumArtist = albumArtist, trackNo = trackNo, discNo = discNo,
    year = year, genre = genre, compilation = compilation, durationMs = 180_000, addedAt = addedAt,
    trackGain = trackGain, trackPeak = trackPeak, albumGain = albumGain, albumPeak = albumPeak,
)
