# AudiMax

A private audiobook player for Android. Point it at the folder where you keep your books and listen. No accounts, ads or tracking, and no internet access at all.

<p>
  <img src="docs/library.png" width="240" alt="The library, with a card to continue the current book">
  <img src="docs/player.png" width="240" alt="The player, with chapter progress, skip buttons, speed, sleep timer and bookmark">
  <img src="docs/widgets.png" width="240" alt="Both widgets on a home screen">
</p>

## Features

**Plays almost anything**
- MP3, M4B, M4A, AAC, Ogg, Opus, FLAC, WAV, WMA, APE, WavPack, Musepack, TTA, TAK, Shorten, ALAC, AIFF, AC3, DTS, TrueHD, AMR, Speex, RealAudio and more
- Android's own decoders handle the common formats; a bundled FFmpeg handles the rest, and takes over if Android trips on a file
- Seeking is exact in every format, so bookmarks stay where you put them, even in long MP3s with a variable bitrate

**Library**
- Finds books in your folders and every folder below: a folder of files, CD 1/CD 2 folders, or one file per book
- Reads titles, authors, narrators, series and covers from tags, folder names and cover images
- Chapters from M4B and other files, cue sheets, OverDrive markers, or one per file
- Browse by book, author, series, narrator or your own shelves; search, sort and filter
- Correct any detail or cover, combine files into one book or split a book. Your files are never changed
- Move or rename your files and your place in them stays
- Coming from Smart AudioBook Player? AudiMax finds the places it saved next to your books and carries on from there

**Listening**
- Remembers your place and speed for each book
- Adjustable speed, silence skipping and a volume boost for quiet recordings
- Books of any length: a sixty-hour file starts as fast as a short one
- Offers the next book when you finish one in a series
- Bookmarks with notes, for one book or all together, and shareable as text
- Sleep timer by minutes or chapters, with a fade-out. Shake the phone to snooze it, even up to two minutes after it stopped. It marks where you fell asleep, and can start by itself at night
- Steps back a little when you resume, further after a longer break
- "Back to…" after a big jump, for when you touch the progress bar by accident
- Listening history and statistics
- Notification, lock screen, headset buttons and Android Auto

**Widgets**
- **Player**, resizable from a cover with a play button up to a full player with chapter controls, bookmark, sleep timer, speed and your other open books
- **Continue listening**, a list of the books you're in the middle of
- Adjustable background transparency

**Backup**
- Save your places, bookmarks, shelves and edited details to one file, and restore them on another phone

## Good to know

- Copy-protected books, such as Audible's AAX, can't be played. The app says so when it finds one.
- Android doesn't let apps use the whole Download folder. Put your books in a folder inside it, or anywhere else.
- Needs Android 8.0 or later.

## Building

You need Android Studio (or its SDK) with NDK 28.2.13676358 and CMake 3.22.1.

```
./gradlew :app:assembleDebug          # installable test version, in app/build/outputs/apk/debug
./gradlew :app:testDebugUnitTest      # tests for everything that doesn't need a phone
```

For a signed release, put a `keystore.properties` next to `settings.gradle.kts` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then run `./gradlew :app:assembleRelease`. Keep a copy of the key somewhere safe: without it you can't update an installed app.

The FFmpeg libraries are checked in, so you only need [tools/ffmpeg/build.sh](tools/ffmpeg/build.sh) to change or update them.

To run the format tests, make the test audio, copy its `formats` and `long` folders to `app/src/androidTest/assets`, connect a phone or emulator and start the tests. They play a tone whose pitch tells the time, so they notice if a seek lands in the wrong second.

```
python tools/test-audio/make_audio.py <path to ffmpeg> <output folder>
tools/device-test.sh
```

With more than one device connected, set `ANDROID_SERIAL` to the one to use.

## Licences

AudiMax includes [FFmpeg](https://ffmpeg.org) 8.1.4, used under the [LGPL 2.1 or later](app/src/main/cpp/ffmpeg/COPYING.LGPLv2.1). It is unmodified; the build script above shows exactly how it was built from the official release.
