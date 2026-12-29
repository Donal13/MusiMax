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

For Android, Windows and Linux.

## Installing

**Windows:** download [MusiMax-1.1.0.msi](installers/MusiMax-1.1.0.msi) and open it. It isn't signed, so Windows may say it protected your PC; choose *More info*, then *Run anyway*. It installs for your account only and needs no administrator.

**Linux:** download [MusiMax-1.0.1-linux-x64.tar.gz](installers/MusiMax-1.0.1-linux-x64.tar.gz) and unpack it. Open a terminal in the unpacked folder and run `./install.sh`. MusiMax is then in your application menu. This installs it for your account only, needs no root and downloads nothing.
- To update, do the same with the newer version.
- To remove it, run `~/.local/lib/musimax/install.sh --uninstall`.
- To try it without installing, run `./musimax` in the unpacked folder.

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
- Take an album off Recently added once it's no longer news to you; it stays in your library
- Import and export M3U

**On Android**
- Notification, lock screen, headset buttons and Android Auto
- Colours from your wallpaper, if you like

**Widget**
- Resizable from a cover with a play button up to a full player with shuffle, repeat and favourite
- Make it tall to see the next songs, and tap one to play it
- Takes its colours from the cover, with adjustable transparency

**Visuals, on Windows**
- MilkDrop, as Winamp had it: over 10,000 presets that move to the music, or only the 552 that came with Winamp
- They change by themselves, every 15 seconds to 3 minutes. Go forward and back through them, or stay on one you like
- In the window or in full screen, with the controls out of the way until you move the mouse
- Press V, or the button next to the volume

**On Windows and Linux**
- Media keys and the system's own media panel, with the cover
- A mini player that stays on top of other windows
- Keyboard shortcuts for everything you do often; they are listed in Settings
- Right-click a song or album for its menu, Ctrl+click to select several, and drop a folder on the window to add it
- Choose which speakers or headphones to play through
- On Linux, uses your desktop's own file dialogs and follows its light or dark theme

**Look and backup**
- Light, dark or pure black, with colours from the covers
- Save your playlists, favourites, play counts and settings to one file, and restore them on another phone or computer

## Good to know

- Copy-protected files, such as old iTunes purchases ending in `.m4p`, can't be played.
- Android doesn't let apps use the whole Download folder. Put your music in a folder inside it, or anywhere else.
- Made for Android 8.0 or later, and for 64-bit Windows 10 or 11.
- The visuals need a graphics card with OpenGL 3.3, which nearly every one since 2010 has. Many of them flash.
- On Linux it needs a 64-bit PC (x86_64) and a system from 2018 or later (glibc 2.28). It plays through PipeWire, PulseAudio or ALSA, and runs on X11 or, on Wayland, through XWayland.
- So far it has been tested on Android 15, Windows 11 and Ubuntu 24.04.
- The library, playlists and settings are in `%APPDATA%\MusiMax` on Windows and in `~/.local/share/musimax` on Linux. They stay there if you uninstall the program.

## Building

You need Android Studio (or its SDK) with NDK 28.2.13676358 and CMake 3.22.1. The Windows installer also needs a full JDK 23, and the Linux package a JDK 23 or newer that has a `jmods` folder.

```
./gradlew :app:assembleDebug       # Android test version, in app/build/outputs/apk/debug
./gradlew :desktop:run             # starts the desktop version
./gradlew :desktop:packageMsi      # Windows installer, in desktop/build/compose/binaries/main/msi
./gradlew :desktop:packageLinux    # Linux package, in desktop/build/linux
./gradlew :shared:desktopTest      # tests for the library, playlists, tags and sound
./gradlew :desktop:test            # tests for the desktop player and its screens
```

The Linux package can be made on Windows too. Download a JDK for Windows and the `jmods` for Linux, both of exactly the same version, and add `-Pmusimax.linux.jdk=<JDK folder> -Pmusimax.linux.jmods=<jmods folder>`.

For a signed release, put a `keystore.properties` next to `settings.gradle.kts` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then run `./gradlew :app:assembleRelease`. Keep a copy of the key somewhere safe: without it you can't update an installed app.

The FFmpeg libraries, projectM and the desktop's native libraries are checked in. To change or update them, use [tools/ffmpeg/build.sh](tools/ffmpeg/build.sh), [tools/projectm/build.sh](tools/projectm/build.sh) and [desktop/native/build.sh](desktop/native/build.sh). [tools/projectm/presets.py](tools/projectm/presets.py) packs the presets.

To test playback on a phone or emulator, make the test music, copy it to the device, add its folder in the test version of the app, and start the tests:

```
python tools/test-music/make_music.py <path to ffmpeg> <output folder>
tools/device-test.sh
```

## Licences

MusiMax includes [FFmpeg](https://ffmpeg.org) 8.1.4, used under the [LGPL 2.1 or later](app/src/main/cpp/ffmpeg/COPYING.LGPLv2.1). It is unmodified; the build script above shows exactly how it was built from the official release. The desktop version plays sound through [miniaudio](https://miniaud.io), which is in the public domain. The Linux version comes with [OpenJDK](https://openjdk.org), under the GPL 2 with the Classpath Exception; its licences are in the package, in `runtime/legal`.

The visuals are drawn by [projectM](https://github.com/projectM-visualizer/projectm) 4.1.8, unmodified and under the [LGPL 2.1](desktop/resources/windows-x64/visuals/LICENCES.txt), in a library of its own. The presets come from the projectM team's collections. Their many authors shared them freely over the past 25 years, but hardly any under a stated licence.
