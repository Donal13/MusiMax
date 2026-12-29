package com.donnydon.musimax

import com.donnydon.musimax.data.db.StatsEntity
import com.donnydon.musimax.data.library.Library
import com.donnydon.musimax.data.library.MusicTags
import com.donnydon.musimax.data.library.SmartList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryTest {
    @Test
    fun discsInTheirOwnFoldersAreOneAlbum() {
        val lib = Library(
            listOf(
                track("C", "X", "Wall", path = "X/Wall/CD 2/01.mp3", trackNo = 1, discNo = 2),
                track("B", "X", "Wall", path = "X/Wall/CD 1/02.mp3", trackNo = 2, discNo = 1),
                track("A", "X", "Wall", path = "X/Wall/CD 1/01.mp3", trackNo = 1, discNo = 1),
            )
        )
        assertEquals(listOf("A", "B", "C"), lib.albums.single().tracks.map { it.title })
        assertEquals(2, lib.albums.single().discs)
    }

    @Test
    fun sameTitleByDifferentArtistsStaysApart() {
        val lib = Library(
            listOf(
                track("1", "Queen", "Greatest Hits", path = "Queen/Hits/1.mp3"),
                track("2", "ABBA", "Greatest Hits", path = "ABBA/Hits/1.mp3"),
                track("3", "Blur", "Greatest Hits", albumArtist = "Blur", path = "x/1.mp3"),
            )
        )
        assertEquals(setOf("Queen", "ABBA", "Blur"), lib.albums.map { it.artist }.toSet())
    }

    @Test
    fun albumArtistHoldsAnAlbumTogetherAcrossFolders() {
        val lib = Library(
            listOf(
                track("1", "A", "Mix", albumArtist = "DJ", path = "one/1.mp3"),
                track("2", "B", "Mix", albumArtist = "DJ", path = "two/2.mp3"),
            )
        )
        assertEquals("DJ", lib.albums.single().artist)
        assertEquals(listOf("A", "B", "DJ"), lib.artists.map { it.name })
        assertEquals(2, lib.artist("dj")!!.tracks.size)
        assertEquals("Mix", lib.artist("a")!!.appearsOn.single().title)
    }

    @Test
    fun guestsDoNotMakeACompilation() {
        val guests = Library(
            listOf(
                track("1", "Queen", "Hot Space", path = "q/1.mp3"),
                track("2", "Queen; David Bowie", "Hot Space", path = "q/2.mp3"),
            )
        )
        assertEquals("Queen", guests.albums.single().artist)
        assertEquals(1, guests.artist("David Bowie")!!.tracks.size)
        val mixed = Library(listOf(track("1", "A", "Now", path = "n/1.mp3"), track("2", "B", "Now", path = "n/2.mp3")))
        assertEquals(Library.VARIOUS, mixed.albums.single().artist)
    }

    @Test
    fun sortingAndSearchingForgiveArticlesAndAccents() {
        val lib = Library(listOf(track("Zoo", "The Beatles"), track("Army of Me", "Björk"), track("A Day", "ABBA")))
        assertEquals(listOf("ABBA", "The Beatles", "Björk"), lib.artists.map { it.name })
        assertEquals("Army of Me", lib.search("bjork army").tracks.single().title)
        assertTrue(lib.search("  ").isEmpty)
        assertTrue(lib.search("nothing here").isEmpty)
    }

    @Test
    fun titleMatchesComeFirst() {
        val lib = Library(listOf(track("Alone", "Heart"), track("Heart of Gold", "Neil Young"), track("My Heart", "X")))
        assertEquals(listOf("Heart of Gold", "My Heart", "Alone"), lib.search("heart").tracks.map { it.title })
    }

    @Test
    fun everyAccentHasALetter() {
        // The two tables must stay in step.
        assertEquals("aaaaaa ceeee iiii noooooo uuuu yy zss", Library.fold("ÀÁÂÃÄÅ ÇÈÉÊË ÌÍÎÏ ÑÒÓÔÕÖØ ÙÚÛÜ ÝŸ ŽŠŚ"))
        assertEquals("rtlg", Library.fold("řťłğ"))
    }

    @Test
    fun smartLists() {
        val a = track("a", addedAt = 1)
        val b = track("b", addedAt = 3)
        val c = track("c", addedAt = 2)
        val lib = Library(listOf(a, b, c))
        val stats = listOf(StatsEntity(a.id, favouriteAt = 5, playCount = 2, lastPlayedAt = 10), StatsEntity(c.id, playCount = 7, lastPlayedAt = 4))
            .associateBy { it.trackId }
        assertEquals(listOf(a), SmartList.FAVOURITES.tracks(lib, stats))
        assertEquals(listOf(c, a), SmartList.MOST_PLAYED.tracks(lib, stats))
        assertEquals(listOf(a, c), SmartList.RECENTLY_PLAYED.tracks(lib, stats))
        assertEquals(listOf(b), SmartList.NEVER_PLAYED.tracks(lib, stats))
        assertEquals(listOf(b, c, a), SmartList.RECENTLY_ADDED.tracks(lib, stats))
    }

    @Test
    fun albumsLeaveRecentlyAddedUntilTheyGetNewSongs() {
        val old = track("a", artist = "X", album = "Old", albumArtist = "X", addedAt = 5)
        val other = track("b", artist = "X", album = "Other", albumArtist = "X", addedAt = 4)
        val stats = mapOf(old.id to StatsEntity(old.id, notNew = true))
        val lib = Library(listOf(old, other))
        assertEquals(listOf("Other"), lib.newAlbums(stats).map { it.title })
        assertEquals(listOf(other), SmartList.RECENTLY_ADDED.tracks(lib, stats))
        assertEquals(2, lib.albums.size)
        val bonus = track("c", artist = "X", album = "Old", albumArtist = "X", addedAt = 9)
        val later = Library(listOf(old, other, bonus))
        assertEquals(listOf("Old", "Other"), later.newAlbums(stats).map { it.title })
        assertEquals(listOf(bonus, other), SmartList.RECENTLY_ADDED.tracks(later, stats))
    }

    @Test
    fun namesFillInForMissingTags() {
        val d = MusicTags.describe("Pink Floyd/The Wall/CD2/03 - Hey You.mp3", emptyMap())
        assertEquals(listOf("Hey You", "Pink Floyd", "The Wall"), listOf(d.title, d.artist, d.album))
        assertEquals(3 to 2, d.trackNo to d.discNo)
        val loose = MusicTags.describe("Daft Punk - One More Time.mp3", emptyMap())
        assertEquals("Daft Punk" to "One More Time", loose.artist to loose.title)
        // A folder of all sorts is not an album, but an artist's own folder is.
        assertEquals("", MusicTags.describe("Music/Loose/Daft Punk - One More Time.mp3", emptyMap()).album)
        assertEquals("Discovery", MusicTags.describe("Daft Punk/Discovery/01 Daft Punk - One More Time.mp3", emptyMap()).album)
        // Names that merely start with a number are left alone.
        assertEquals("99 Luftballons", MusicTags.describe("x.mp3", mapOf("title" to "99 Luftballons")).title)
    }

    @Test
    fun tagsWin() {
        val d = MusicTags.describe(
            "Some/Folder/07 junk.mp3",
            mapOf("title" to "Song", "artist" to "Me", "track" to "4/12", "disc" to "1/2", "date" to "2011-05-01", "originaldate" to "1975", "compilation" to "1"),
        )
        assertEquals("Song", d.title)
        assertEquals("", d.album)
        assertEquals(listOf(4, 1, 1975), listOf(d.trackNo, d.discNo, d.year))
        assertTrue(d.compilation)
    }
}
