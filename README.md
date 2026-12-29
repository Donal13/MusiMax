# MusiMax

A private music player for the songs you own. Point it at the folder with your music and listen. No accounts, ads or tracking, and no internet access at all.

<p>
  <img src="docs/library.png" width="240" alt="The library, showing albums by cover">
  <img src="docs/player.png" width="240" alt="The player, coloured after the cover">
  <img src="docs/widget.png" width="240" alt="The widget on a home screen, with the next songs">
</p>

<p>
  <img src="docs/windows.png" width="744" alt="The Windows version: the home screen with the player along the bottom">
</p>

For Android and Windows. A Linux version is planned; it will share nearly everything with the one for Windows.

## Installing

**Windows:** download [MusiMax-1.0.0.msi](installers/MusiMax-1.0.0.msi) and open it. It isn't signed, so Windows may say it protected your PC; choose *More info*, then *Run anyway*. It installs for your account only and needs no administrator.

**Android:** build the app yourself, as described [below](#building).

## Features

**Plays almost anything**
- MP3, FLAC, AAC, ALAC, Ogg, Opus, WAV, AIFF, WMA, APE, WavPack, Musepack, TTA, TAK, AC3, DTS and more
- A bundled FFmpeg plays them all. On Android, the system's own decoders handle the common formats, and FFmpeg takes over if they trip on a file
- Songs follow each other without a gap, and albums with a cue sheet are split into their songs exactly
- Seeking is exact, also in MP3s with a variable bitrate

**Library**
- Finds the music in your folders and every folder below, and picks up new songs each time it opens
- Browse by song, album, artist, genre or folder; sort, search, or drag along the edge to jump to a letter
- Songs you move or rename keep their favourites, play counts and places in playlists
- Your files are never changed

**Listening**
- A queue you can rearrange, add to and save, and that is still there after a restart
- 10-band equalizer with presets, extra bass, balance and mono
- Evens out the volume by song or album, from the ReplayGain tags in your files
- Lyrics from tags or `.lrc` files, moving along with the song
- Sleep timer that fades out or lets the last song finish

**Playlists**
- Your own, plus favourites, recently added, recently played, most played and never played
- Import and export M3U

**On Android**
- Notification, lock screen, headset buttons and Android Auto
- Colours from your wallpaper, if you like

**Widget**
- Resizable from a cover with a play button up to a full player with shuffle, repeat and favourite
- Make it tall to see the next songs, and tap one to play it
- Takes its colours from the cover, with adjustable transparency

**On Windows**
- Media keys and Windows' own media panel, with the cover
- A mini player that stays on top of other windows
- Keyboard shortcuts for everything you do often; they are listed in Settings
- Right-click a song or album for its menu, Ctrl+click to select several, and drop a folder on the window to add it
- Choose which speakers or headphones to play through

**Look and backup**
- Light, dark or pure black, with colours from the covers
- Save your playlists, favourites, play counts and settings to one file, and restore them on another phone or computer

## Good to know

- Copy-protected files, such as old iTunes purchases ending in `.m4p`, can't be played.
- Android doesn't let apps use the whole Download folder. Put your music in a folder inside it, or anywhere else.
- Made for Android 8.0 or later, and for 64-bit Windows 10 or 11. So far it has been tested on Android 15 and Windows 11.
- On Windows, the library, playlists and settings are in `%APPDATA%\MusiMax`. They stay there if you uninstall the program.

## Building

You need Android Studio (or its SDK) with NDK 28.2.13676358 and CMake 3.22.1. The Windows version also needs a full JDK 23.

```
./gradlew :app:assembleDebug       # Android test version, in app/build/outputs/apk/debug
./gradlew :desktop:run             # starts the desktop version
./gradlew :desktop:packageMsi      # Windows installer, in desktop/build/compose/binaries/main/msi
./gradlew :shared:desktopTest      # tests for the library, playlists, tags and sound
./gradlew :desktop:test            # tests for the desktop player and its screens
```

For a signed release, put a `keystore.properties` next to `settings.gradle.kts` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then run `./gradlew :app:assembleRelease`. Keep a copy of the key somewhere safe: without it you can't update an installed app.

The FFmpeg libraries and the desktop's native library are checked in. To change or update them, use [tools/ffmpeg/build.sh](tools/ffmpeg/build.sh) and [desktop/native/build.sh](desktop/native/build.sh).

To test playback on a phone or emulator, make the test music, copy it to the device, add its folder in the test version of the app, and start the tests:

```
python tools/test-music/make_music.py <path to ffmpeg> <output folder>
tools/device-test.sh
```

## Licences

MusiMax includes [FFmpeg](https://ffmpeg.org) 8.1.4, used under the [LGPL 2.1 or later](app/src/main/cpp/ffmpeg/COPYING.LGPLv2.1). It is unmodified; the build script above shows exactly how it was built from the official release. The desktop version plays sound through [miniaudio](https://miniaud.io), which is in the public domain.
