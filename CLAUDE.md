# MusiMax: notes for working on this codebase

Private music player for the owner's own files (Kotlin, Compose Multiplatform, FFmpeg; Media3 on Android). For Android, Windows and Linux. Sibling of the owner's AudiMax (audiobooks) and PodMax (podcasts) apps. **No tracking, ads, AI features or network access**: the manifest has no INTERNET permission, and libraries that add one must have it removed. The desktop version opens no network sockets either (its two sockets are files: one to bring a running copy to the front, one to the Linux message bus).

## Layout
- `shared/`: a multiplatform library with an Android and a `desktop` target. `./gradlew :shared:compileKotlinDesktop` has to keep working, so nothing in `commonMain` can use Android classes.
  - `data/db/`: Room. `data/library/`: `Scanner` (folders to songs), `MusicTags`, `Cue`, `Lyrics`, `M3u`, `Library` (albums, artists, search; built in memory from the songs). `data/`: `MusicRepository`, `Backup`, `settings/`.
  - `audio/`: `Probe` (which engine plays what), `SoundProcessor` (equalizer, bass, balance, mono, levelling, limiter; plain Kotlin), `ReplayGain`.
  - `playback/`: `MusicPlayer` (what a platform's player must do), `QueueOrder`.
  - `ui/`: every screen. `AppModel.kt` has navigation and `Platform`, the few things a platform must provide (pickers, back, system colours, widget); `Desktop` is what only a computer has (output devices, mini player) and is null on Android.
- `app/`: Android only.
  - `playback/`: `PlaybackService` (MediaLibraryService: notification, headset, Android Auto), `QueuePlayer` (the queue on ExoPlayer), `AndroidMusicPlayer` (the screens' hold on the service), `SoundOutput`, `MediaItems`.
  - `audio/` and `src/main/cpp/`: FFmpeg through JNI, the MP3 index, prebuilt FFmpeg static libraries per ABI.
  - `files/`: folder access (SAF). `widget/`: the Glance widget. `PlayerWidgetPlan` decides what goes where at a size (`PlayerWidgetLayout`), `WidgetTones` its colours, `WidgetBackdrop` draws the background.
- `native/musimax.cpp`: the FFmpeg bridge, shared by Android and desktop. Test both after a change.
- `desktop/`: Windows and Linux, plain Kotlin/JVM.
  - `playback/`: `PlayQueue` (the queue, immutable), `AudioEngine` (one thread: decode, process, write), `DesktopPlayer` (what the screens hold).
  - `audio/`: `SoundOut` over miniaudio. `files/`, `system/` (media keys, file dialogs, single instance, data folder; `Linux*` is D-Bus), `ui/` (windows, shortcuts, mini player; `LinuxLook` is theme and scale).
  - `visuals/`: MilkDrop through projectM, Windows only. `Visuals` (its thread, when to go on), `Presets`; `ui/VisualsScreen`. `Desktop.visuals` is null where the files are missing.
  - `native/`: `output.cpp` (sound card), `windows.cpp` (media panel, file dialogs, title bar), `visuals.cpp` (its own library, `musimax-visuals.dll`), prebuilt FFmpeg and projectM. Built into `resources/<system>/`, which is checked in.
  - `linux/`: launcher, `install.sh` and menu entry of the Linux package.

## Design decisions
- **Two engines.** Android decodes the pairs in `Formats.nativePairs`; everything else goes to FFmpeg. A file that fails natively is switched to FFmpeg and that is remembered (`tracks.engine`).
- **`FfmpegDataSource` presents a song as one WAV (RF64) stream**, so ExoPlayer seeks by byte position. Songs from a cue sheet always use it, and are cut to the sample so they join without a gap. The declared length can be an estimate; `MeasuringWavExtractor` corrects it once the end is read.
- **VBR MP3s use our own frame index** (`IndexedMp3Extractor`): Media3's index seeking does nothing when the file has a Xing table, which is only good to 1/256 of the file.
- **The queue is ExoPlayer's playlist plus its shuffle order.** Everything public in `QueuePlayer` counts in playing order.
- **Volume levelling changes with the sound, not the display.** The next song is decoded before the current one ends, so `SongAwareRenderer` looks up the song of each buffer.
- **On desktop everything goes through FFmpeg into one output stream** at the device's rate that stays open from song to song, so songs join without a gap. `marks` says which song each place in the stream belongs to; what the screens show is what is heard, not what was decoded. A changed queue takes back what was already written.
- Each new progress position redraws the desktop window; `rememberProgress` keeps the steps as large as can go unseen.
- **The visuals are drawn off screen, read back and shown as a picture in the Compose window**, so controls can lie on top and nothing is a second window. projectM insists on framebuffer 0, which a hidden window doesn't have: `visuals.cpp` replaces GLEW's `glBindFramebuffer`. The picture read is the one before, or every frame would wait for the graphics card. It takes 3 to 4 ms at 3440 x 1440.
- They get their sound from `Output::peek`: what is about to be heard, before the volume. Everything OpenGL happens on the thread `Visuals`.
- MilkDrop reads a preset's formula lines as one, projectM doesn't: `presets.py` joins names that break off at the end of a line, which saves about 60 presets.
- In `windows.cpp` the media controls are declared by hand, as Zig has no WinRT headers. The order of virtual functions is the interface: never add one in between.
- **Linux goes through D-Bus** (`dbus-java`): MPRIS for media keys and panels, xdg-desktop-portal for file dialogs (else Swing's) and the dark theme. Everything has to work without a bus as well.
- **On Linux the program leaves with `_Exit`** (`NativeSystem.leave`), as an ordinary exit hung one time in four in libGLX. So whatever has to be saved is saved in `Main`'s shutdown hook, which also runs on logout. **Nothing in that hook may touch AWT**: on Windows it hangs for ever, also through default values that the serializer compares with (`WindowPlace`).
- Java takes only whole scale factors on Linux; `LinuxLook.zoom` does the rest, also for sizes of windows. It also counts sideways scrolling as mouse buttons 4 and 5, so back is 6.
- What lies over a screen (menu, sheet, dialog) calls `BackCloses`, or Escape and the mouse's back button would leave the screen behind it. Use `Menu` instead of `DropdownMenu`.
- miniaudio doesn't notice when PulseAudio takes a device away: `Output::alive` does.
- The desktop's data is in `%APPDATA%\MusiMax` or `$XDG_DATA_HOME/musimax`. **Give every test run its own** with `-Dmusimax.data=<folder>` (for the built program through `JAVA_TOOL_OPTIONS`), or it opens the owner's library.
- Songs are matched across rescans by path, then by fingerprint, so moved files keep their stats and playlists. Songs that vanish are only marked missing. What the listener adds (favourites, counts, `notNew` for what was taken off Recently added) is in `stats`, apart from what the scan writes.
- The listener's files are never written to.
- Settings are one JSON string (`AppSettings`); every field needs a default. Open them only with `Settings.open`, which starts again with the defaults when the file is damaged; without that the app would never open again.
- Since Android 15 only an app that is on screen or already playing in the foreground gets audio focus. The widget's taps and headset buttons are allowed; a test without a screen isn't.
- Widget actions connect a MediaController and keep it for 3 seconds, or Android stops the service before it reaches the foreground. Taps are handled one at a time, so an action must return at once: `CommandAction` releases the controller later, in the app's scope.
- **The widget looks like those of AudiMax and PodMax**, which the owner has above each other: the sharp cover only behind the text, and the buttons on a panel in the cover's main colour (`Colors.seed`), darkened until white is readable. One row high and four cells wide the panel is as wide as theirs (158 dp on a Pixel 9a); change the sizes in all three or in none.
- The widget's background is one picture per size. The opacity setting then applies to it evenly and never to text or buttons, and it can have round corners before Android 12. Android allows a widget's pictures one and a half screens together, for upright and sideways and with the next songs' covers, so it stays under a third of a screen.
- The widget reads its covers before `provideContent`, or it would flash without them at every update.
- For up to a minute after a change Glance keeps a widget's content alive, and `updateAll` then does nothing. So whatever the widget depends on must be observed inside `provideContent`; `AppContainer.systemChanges` does it for the size of text and the wallpaper's colours.
- An icon that is white can't be made fainter by a see-through tint; give the `Image` an alpha.
- Launchers' cells differ a lot in height: check a changed widget at every size, also one row high.

## Toolchain pins
AGP 8.13.2 / Gradle 8.14 / Kotlin 2.3.21 / KSP 2.3.10 / Compose Multiplatform 1.11.1 / Media3 1.10.1 / Room 2.8.5 / Glance 1.2.0 / NDK 28.2.13676358. Compose Multiplatform 1.12 and newer AndroidX lines need AGP 9 and compileSdk 37, so upgrade deliberately. `IndexedMp3Extractor` and `SongAwareRenderer` rely on Media3 internals; rerun the device tests after a Media3 upgrade.

## Build and test
- `./gradlew :desktop:test`: the desktop player (gapless joins to the sample, seeking, queue, restart), every screen drawn to `desktop/build/screens`, a real window. Silent. With `MUSIMAX_TEST_MUSIC=<folder from make_music.py>` also every format.
- `./gradlew :desktop:run`, `:desktop:createDistributable` (program folder), `:desktop:packageMsi` (installer). They need a full JDK 23, the test and the compiler don't.
- `./gradlew :desktop:packageLinux`: the `.tar.gz` with its own Java, also on Windows with `-Pmusimax.linux.jdk=<Windows JDK> -Pmusimax.linux.jmods=<Linux jmods of the same version>` (Temurin 25 so far). Its launcher needs Java 23 or newer.
- The task `usedIcons` packs only the icons that the code names (36 MB become 135 KB). It finds them in the class files, so never look up an icon by a name put together at run time.
- `desktop/native/build.sh [windows] [linux]`: builds the native library for both systems on either, with Zig from pip.
- `./gradlew :shared:desktopTest`: library, scanner (on a real in-memory database), files, sound, colours.
- `./gradlew :app:testDebugUnitTest`: the widget's layout at every size and text size, and its colours.
- `tools/device-test.sh [Class#method ...]`: `PlaybackTest` on a connected device: every song to its end, gapless joins, exact seeking, queue, levelling, sleep timer, Android Auto. It plays what is in the debug app's library, so first add the music from `tools/test-music/make_music.py`. `SONGS=part-of-a-path` limits it to some files, for trying other formats.
- Room is at schema version 2, exported to `shared/schemas/`. Entity changes need a version bump **and a migration** (`AutoMigration` does for a new column with a default; `MigrationTest` opens a database of version 1).
- FFmpeg: `tools/ffmpeg/build.sh` per ABI, or `windows`/`linux` for the desktop. Keep it LGPL: never enable GPL or nonfree parts.
- projectM: `tools/projectm/build.sh` (Zig, with the Android SDK's CMake). `tools/projectm/presets.py` packs presets and textures into `resources/windows-x64/visuals`; after an update of projectM try them all again and renew `leave-out.txt`.
- Released installers are in `installers/`, stored with Git LFS because GitHub refuses ordinary files over 100 MB.
- Release signing: `keystore.properties` and a `.jks`, both gitignored.
- The headless emulator crashes on this machine; use `emulator -avd <name> -qt-hide-window -no-audio -no-snapshot-save`.
- `uiautomator dump` returns nothing while music plays, because the progress bar never rests. Pause first.
