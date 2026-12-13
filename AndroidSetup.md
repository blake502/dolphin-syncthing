# How to Set Up an Android Development Environment

If you'd like to contribute to the Android project, but do not currently have a development environment setup, follow the instructions in this guide.

## Prerequisites

* [Android Studio](https://developer.android.com/studio/)

Install Android Studio with the default options if you do not already have it.

## Setting Up Android Studio

1. Open the `Source/Android` project in Android Studio, let any background tasks finish, and Android Studio will automatically download the required SDK components and tooling.
2. Use the hammer icon or **Build > Assemble 'app' Run Configuration** to compile the `:app` module, then choose **Build > Generate App Bundles or APKs > Generate APKs** to produce the APK in `Source/Android/app/build/outputs/apk`.

## Import the Dolphin code style

The project maintains a custom IntelliJ/Android Studio style file to keep Java and Kotlin formatting consistent.

* Go to **File > Settings > Editor > Code Style** (or **Android Studio > Settings > Editor > Code Style** on macOS).
* Click the gear icon and choose **Import Scheme**.
* Select `Source/Android/code-style-java.xml` from the repository.
* Ensure that Dolphin-Java is selected.

## Format code before opening a pull request

Before committing or submitting a pull request, reformat any Java or Kotlin files you modified:

* Use **Code > Reformat Code** (or press `Ctrl+Alt+L`/`⌥⌘L` on macOS) with the Dolphin code style selected.
* Re-run formatting after edits to keep spacing, imports, and wrapping consistent with the rest of the project.

## Compiling from the Command-Line

For command-line users, any task may be executed with `cd Source/Android` followed by `gradlew <task-name>`. In particular, `gradlew assemble` builds debug and release versions of the application (which are placed in `Source/Android/app/build/outputs/apk`).

## Syncthing save sync

The Android build requires Go 1.26.2 or later to compile the bundled Syncthing engine. Put `go` on your PATH or set `DOLPHIN_SYNCTHING_GO` to the executable’s absolute path. Gradle uses Git to apply Dolphin’s patch to the checksum-pinned Syncthing source archive and compiles it with Dolphin’s NDK for `arm64-v8a` and `x86_64`. The APK includes the upstream license, source link, and patch in its assets.

1. Open **Syncthing Save Sync** from the game library toolbar or **Settings → Config → User Data**. Choose **Sync now** to generate Dolphin’s device ID, then add that ID as a remote device on your NAS or other Syncthing peer.
2. Enter the peer’s device ID in Dolphin. Share each matching folder with Dolphin on the peer, enter its **Folder ID** in Dolphin, then choose **Sync now**. On Android 17 and later, grant local network access for direct LAN connections.
3. With automatic sync enabled, Dolphin checks the peer when you open the library and refreshes a check older than two minutes when you launch a game. The library icon opens sync settings and shows whether a check is running, complete, waiting, or in error. While a check is incomplete, you can **Wait for sync** or **Play with local saves**.
4. Dolphin stops Syncthing before the game accesses the save files. At game exit, Dolphin scans the saves and syncs until both devices report completion. An automatic attempt lasts about a minute. If the peer is unavailable, Dolphin shows **Upload pending** and retries when you return to the library. A NAS that stays online lets either device sync at different times.

**Sync now** waits for both devices to be up to date. It can keep waiting for the peer or a large scan past the automatic time limit. Choose **Stop sync** to end the manual attempt.

| Dolphin option | Folder relative to the Dolphin user directory |
| --- | --- |
| GameCube saves | `GC` |
| Wii titles and saves | `Wii/title` |
| Save states | `StateSaves` |

Each share uses the entire listed directory. `Wii/title` may contain installed titles and other title data alongside saves. Use the same Dolphin build on both ends if you sync save states. Custom memory-card paths outside the listed folders require separate handling. Make a save backup before adding a populated folder. Syncthing propagates changes and deletions in both directions, and Dolphin keeps up to five versions of files changed or deleted by the other device.

The debug APK installs alongside the release app with its own user directory. To bring existing saves into the debug build, use **Export User Data** in the existing Dolphin installation and **Import User Data** in the debug build before setting up sync.

## Android release versions

The Android version name combines the upstream Dolphin build and the fork revision, such as `2609-358-syncthing.1`. Update `upstreamDolphinVersion` and its commit comment in `Source/Android/app/build.gradle.kts` when changing the upstream base. Start `forkRevision` at 1 for each new upstream base and increment it for each subsequent release on that base. Increase Android's `versionCode` for every public release, including releases based on a different upstream build, so Android can install updates in place.
