# AudiMax: notes for working on this codebase

Private, Android-only audiobook player (Kotlin, Jetpack Compose, Media3, FFmpeg). Sibling of the owner's PodMax app. **No tracking, ads, AI features or network access**: the manifest has no INTERNET permission, and libraries that add one must have it removed.

## Layout
- `audio/`: `NativeAudio` (JNI: probe, cover, PCM decoder, MP3 index), `Formats` (which engine plays what), `FfmpegDataSource`.
- `data/`: Room (`db/`), settings (DataStore), `LibraryRepository`, `Backup` (JSON). `data/library/`: `LibraryScanner` (SAF folders to books), and in plain Kotlin with unit tests `Grouping` (files to books), `Tags`, `Chapters`, `Series` (what to offer next) and `SavedPlaces` (Smart AudioBook Player's `position.sabp.dat`, read by `JavaStream`).
- `playback/`: `PlaybackService` (MediaLibraryService: notification, headset, Android Auto, history), `BookPlayer`, `PlayerConnection` (the UI's hold on the service), `NowPlaying` (in-process state for UI and widgets), `SleepTimer`, `IndexedMp3Extractor`, `LongMp4Extractor` with `Mp4Index`.
- `widget/`: Glance widgets. `PlayerWidgetPlan` decides what goes where at a size (`PlayerWidgetLayout`), `WidgetBackdrop` draws the background. `ui/`: Compose screens; `AppUi.kt` has navigation.
- `app/src/main/cpp/`: `audimax.cpp`, `mp3index.cpp`, and prebuilt FFmpeg static libraries per ABI.

## Design decisions
- **Two engines.** Android decodes the pairs in `Formats.nativePairs`; everything else goes to FFmpeg. A file that fails natively is switched to FFmpeg and that is remembered (`files.engine`).
- **`FfmpegDataSource` presents any file as one WAV (RF64) stream**, so ExoPlayer seeks by byte position and speed, silence skipping and volume boost work unchanged. The WAV length comes from the library's duration, because some formats (TrueHD, RealAudio, Shorten) don't state one.
- **Seeking must be exact**, or bookmarks drift. VBR MP3s use our own frame index: Media3's `FLAG_ENABLE_INDEX_SEEKING` does nothing when the file has a Xing table, which is only good to 1/256 of the file.
- **MP4s of six hours or more are read by `LongMp4Extractor`.** Media3 keeps 24 bytes per AAC frame on the Java heap, and FFmpeg 32 in native memory: a 63-hour book needs over 230 MB and Android allows 256. `Mp4Index` looks frame sizes up in the file instead. Anything unusual (several edits, two sound tracks, other codecs) returns null and goes to Media3. Its reads use `pread`, because an interrupted `FileChannel` closes itself and Media3 interrupts its loader on every seek.
- **`BookPlayer` holds a book's files as ExoPlayer's playlist but shows the session chapters.** Inside the app, positions are milliseconds in the whole book; only `BookPlayer` translates.
- Books are matched across rescans by key, then by fingerprint (sizes and lengths, not names), so moved or renamed files keep their progress. Version 1.0 used names, and `Backup` still accepts its fingerprints. `files.groupOverride` holds manual combine/split.
- The listener's files are never written to.
- `SleepTimer.cancel()` is the listener turning it off, which keeps it from starting by itself that night; `stop()` is for everything else.
- Widget actions connect a MediaController and keep it for 3 seconds, or Android stops the service before it reaches the foreground. Taps are handled one at a time, so an action must return at once: `WidgetCommands.run` releases the controller later, in the app's scope.
- Widget buttons also work after Android closed the app: they load the last book first and leave it paused. The sleep timer is the exception and starts playing, because it ends with the player.
- The player widget looks like PodMax's: text on the left or on top, skip buttons around play, and the chapter buttons below those. The cover is only behind the text; the buttons are on its `mainColor` (the player screen uses it too), darkened until white is readable.
- The widget's background is one picture per size. The transparency setting then applies to it evenly and never to text or buttons, and it can have round corners before Android 12.
- The player widget loads its book and cover before `provideContent`, or it would flash empty at every update.
- Widgets redraw on player events and when the app is left (`MainActivity.onStop`), not on every settings change.

## Toolchain pins
AGP 8.13.2 / Kotlin 2.3.21 / KSP 2.3.10 / Compose BOM 2026.06.01 / Media3 1.10.1 / Glance 1.2.0 / NDK 28.2.13676358. Newer AndroidX lines need AGP 9 and compileSdk 37, so upgrade deliberately. `IndexedMp3Extractor` relies on Media3 internals (first sample after a seek belongs to the seek position) and `LongMp4Extractor` on how it calls `seek`; rerun `FormatsTest` after a Media3 upgrade.

## Build and test
- `./gradlew :app:testDebugUnitTest`: grouping, chapters, saved places, MP4 index, series, backup matching, widget layouts.
- `tools/device-test.sh [Class#method [file-name-part]]`: `FormatsTest` (every format, both engines), `BrowseTest` (Android Auto) and `SleepTimerTest` on a connected device. Set `ANDROID_SERIAL` when the owner's phone is plugged in too. Test audio is generated and gitignored; see the README. `assets/samples` holds rarer files (APE, Musepack, TAK, Shorten, WMA variants) from FFmpeg's FATE suite.
- Low-bitrate MP3s start with up to 0.4 s of silence after a seek on Android's decoder (bit reservoir), and Speex and RealAudio bend pure tones. The tests allow for both.
- Room is at schema version 2, exported to `app/schemas/`. Version 2 has the same tables; the migration recalculates fingerprints. Entity changes need a version bump **and a migration**.
- FFmpeg: `tools/ffmpeg/build.sh` per ABI. Keep it LGPL: never enable GPL or nonfree parts.
- Release signing: `keystore.properties` and a `.jks`, both gitignored.
- The headless emulator crashes on this machine; use `emulator -avd <name> -qt-hide-window -no-audio -no-snapshot-save`.
