# Harmony

A local Android music player built with Kotlin and AndroidX Media3, designed around soft gradient surfaces, custom pill-shaped bottom sheets, and persistent playback state.

## Features

- **Local Audio Library (`MediaStore`):** Automatically scans device audio with real-time search across song titles, artists, and albums.
- **Background Playback (`Media3 MediaSessionService`):** Smooth playback managed through `MediaController` with repeat modes (Off, Queue, Single Track), shuffle support, and queue inspection.
- **Multi-Field Sorting:** Unified Sort bottom sheet supporting 10 sort criteria (Song Name, Artist, Album, Folder, Added Time, Play Count, Year, Duration, File Size, and Random) with context-aware ascending/descending labels.
- **Listening Stats & Year Wrap-Up:** Tracks local play history to generate a **Most Listened** ranking (with one-tap "Play Top Queue") and an annual **Year Wrap-Up** summary highlighting top songs, top artists, and peak listening month.
- **Session Persistence (`PlaybackPrefs`):** Saves the active queue, current track index, and shuffle state across app restarts.
- **Home Screen Mini Player (`HarmonyMiniWidget`):** Displays the last or currently active track directly on the Android home screen with quick launch and playback access.

## Tech Stack

- **Language:** Kotlin
- **UI & Components:** XML Layouts, Material 3 (`BottomSheetDialog`), `RecyclerView`, `AppWidgetProvider`
- **Audio Engine:** AndroidX Media3 (`ExoPlayer`, `MediaSessionService`, `MediaController`)
- **Storage:** Android `MediaStore` ContentResolver & `SharedPreferences` (JSON serialization)

## Roadmap

- [ ] Song Action Sheet (Play Next, Add to Queue, Go to Album / Artist)
- [ ] Shuffled queue ordering & unshuffle restoration polish
- [ ] Dark / Night theme palette (`values-night`)
- [ ] Expanded widget controls (Previous / Next track buttons)
- [ ] Custom adaptive launcher icon

## Getting Started

1. Clone the repository:
   ```bash
   git clone [https://github.com/zamijahtomp/Harmony.git](https://github.com/zamijahtomp/Harmony.git)
2. Open the project in Android Studio (Ladybug or newer recommended).
3. Sync Gradle and run the app configuration on an Android device or emulator (API 26+, with local audio files stored on the device).
