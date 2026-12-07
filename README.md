# backupborrowbox

Backs up BorrowBox audiobooks from the phone and joins each book into a single MP3 with chapters.

## What it does

BorrowBox keeps downloaded audiobooks in its private folder (`/sdcard/Android/data/com.bolindadigital.BorrowBoxLibrary/files`). The app uses Shizuku and a bound AIDL `IFileService` to read that folder. It copies each book's parts, writes ID3v2 tags with chapter frames, and saves one MP3 per book.

`backup_borrowbox.py` does the same job from a PC over ADB. It pulls each book to `~/Downloads` and joins it into one MP3. The ADB path is hard-coded near the top of the script.

```mermaid
flowchart LR
  BB["BorrowBox private files"] -->|Shizuku + IFileService| APP["backup-borrowbox app"]
  APP --> MP3["One MP3 per book (ID3 chapters)"]
  BB -->|"adb pull"| PY["backup_borrowbox.py on PC"] --> MP3PC["~/Downloads/*.mp3"]
```

The app needs [Shizuku](https://shizuku.rikka.app/) running on the phone.

## Requirements

- Android Studio (or the Gradle wrapper with a JDK 17+)
- minSdk 24, targetSdk 36

Built with Kotlin and Jetpack Compose. Application ID: `com.example.backup_borrowbox`.

### Permissions

- `INTERACT_ACROSS_USERS_FULL`
- `MANAGE_EXTERNAL_STORAGE`
- `READ_EXTERNAL_STORAGE`
- `WRITE_EXTERNAL_STORAGE`

## Build and run

```sh
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew installDebug         # install on a connected device
```

Or open the folder in Android Studio and press Run.

## Project layout

```
app/src/main/
java/com/example/backup_borrowbox/FileService.kt
java/com/example/backup_borrowbox/MainActivity.kt
```

## Licence

Private, all rights reserved.
