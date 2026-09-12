# Lock Cover

Your **lock-screen wallpaper becomes the album art of whatever is playing**, and the moment the
music stops your own wallpaper comes back. Home screen untouched. No root, no internet, no
account, ~100 KB APK.

```
music starts  ->  read that app's media session  ->  paint album art into a wallpaper-sized
                  canvas  ->  write it to the lock-screen wallpaper slot only
music stops   ->  write back the copy of your wallpaper that was saved on the first override
```

Everything in this folder was built and checked on 2026-09-12:

| file | what it is |
|---|---|
| `LockCover-1.0.apk` (in `/home/user`) | signed release APK, ready to install |
| `lock-cover/build/lockcover.apk` | the same app built by `build.sh` (no Gradle) |
| `lock-cover/app/build/outputs/apk/release/app-release.apk` | the same app built by Gradle |
| `lock-cover/preview-styles.png` | what the three looks produce, rendered by the app's own algorithm |

---

## Install

**By hand (no computer needed):** copy `LockCover-1.0.apk` to the phone, open it from the
Files app, allow *Install unknown apps* for Files when asked, install.

**From a computer with adb:**

```bash
adb install -r LockCover-1.0.apk
```

If it says `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, an APK signed with a different key is already
installed — uninstall the old one first.

## First run

1. Open **Lock Cover**.
2. Tap **Notification access** → find *Lock Cover* → switch it on. This is the only permission
   the app needs; Android asks you to confirm it because a notification listener can read
   notifications (see *Why notification access* below).
3. Leave **Change the lock screen while music plays** ticked.
4. Press **Test wallpaper** first if you want to confirm the wallpaper write works on your phone
   (it paints a sample cover, no music involved). Then press **Restore my wallpaper**.
5. Play anything in Spotify / YouTube Music / Poweramp / AIMP / VLC / JioSaavn / etc., lock the
   phone, and look at it.

The bottom of the screen shows the last events ("no artwork exposed for ...", "setBitmap
failed: ...", "original lock screen wallpaper restored") which is what to read if it misbehaves.
The same lines are in logcat under `adb logcat -s LockCover`.

## The three looks

* **Album art on a blurred backdrop** (default) — the cover centred, the rest a blurred
  enlargement of itself, so nothing is cropped.
* **Fill the screen** — the cover centre-cropped to the whole panel.
* **Centred on black** — no blur, no crop.

All three add a darkening you can dial with the *Darken* slider so the clock and the
notifications stay readable, plus extra shading at the very top and bottom.
`preview-styles.png` was rendered with the same blur kernel and the same ratios the app uses.

## Requirements

* **Android 7.0 or newer.** `WallpaperManager.FLAG_LOCK` — the separate lock-screen wallpaper
  slot — arrived in API 24, as did `getWallpaperFile(int)`, which is how the original wallpaper
  is remembered. On older Android there is no way to set *only* the lock screen, so there is no
  fallback and none is pretended at.
* No other permission than `SET_WALLPAPER`, which is normal (granted at install).
* No foreground service, no "ignore battery optimisation", no autostart permission: Android binds
  a notification listener itself and keeps it alive, so events arrive with the screen off.

## Why notification access

Reading another app's *now playing* information is only possible through
`MediaSessionManager.getActiveSessions(yourListenerComponent)` — and that call is gated behind
notification access on every Android version. That is the entire reason for it:

* the app subscribes to media sessions and takes `MediaMetadata` (title, artist, album art bitmap);
* notification posted/removed events are used only as a "something changed, look again" signal;
* nothing is stored, uploaded, or even kept: the only files the app writes are your own previous
  wallpaper backup and its settings, both in its private data directory.

If you would rather not grant it, there is no other way to do this without root.

## How it is built

| piece | file |
|---|---|
| the bound service Android starts for us | `MusicListenerService.java` |
| watching sessions, deciding apply/restore | `MediaWatcher.java` |
| backup, compositing, writing the wallpaper | `WallpaperEngine.java` |
| blur kernel | `Blur.java` |
| settings screen (plain framework widgets, no AndroidX) | `MainActivity.java`, `res/layout/main.xml` |

Decisions worth knowing:

* **What counts as playing.** `STATE_PLAYING`, `BUFFERING`, `CONNECTING` and the skip/seek states;
  `PAUSED`, `STOPPED`, `NONE`, `ERROR` are not. A `MediaController` has no "state changed"
  callback, so while something is playing the state is re-read every 1.5 s, and the poll drops to
  9 s when idle (plus an immediate rescan on every media-session or notification event).
* **Only one repaint per track.** The wallpaper is rewritten when title+artist change, so
  a 30-second poll does not churn the wallpaper or the flash.
* **Canvas size.** The picture is composed at `max(screen, getDesiredMinimum*)` and a multiple of
  16, because a bitmap smaller than the system's minimum is either refused
  (`IOException: Invalid bitmap dimensions`) or cropped for parallax. It is also capped at 9 Mpx so
  a tablet cannot make the app allocate a 40 MB bitmap, and `setBitmap(..., FLAG_LOCK)` is called
  with `destHintAlwaysSizedForArtwork = true` (with a retry using `false`) so the system shows the
  image instead of cropping it.
* **Restoring.** Before the first override the app saves a copy of the lock wallpaper — the raw
  wallpaper file when `getWallpaperFile(FLAG_LOCK)` allows it (byte-exact, no re-encode), otherwise
  a rendered PNG of the drawable. On stop it writes those bytes back with `setStream`.
  If it cannot read either, restoring falls back to `clear(FLAG_LOCK)` and says so in the log.
* **Your manual change wins.** The wallpaper id is recorded when we set ours; if you change the
  lock wallpaper while music plays, the app notices, leaves your choice alone and forgets the
  backup instead of overwriting it.
* **Live wallpapers.** An app is not allowed to switch a live wallpaper back on. The app detects
  one, and after stopping music it tells you to re-pick it in *Settings → Wallpaper* rather than
  silently leaving its own picture there.

## Settings

| switch | default | effect |
|---|---|---|
| Change the lock screen while music plays | on | off restores the wallpaper immediately and stops everything |
| Look | blurred backdrop | the three compositing modes above |
| Restore my wallpaper as soon as music pauses | on | off keeps the art up while paused and only restores when the player's session goes away |
| Darken | 20 % | 0–60 % black overlay for text legibility |
| Check now | – | forces one rescan |
| Test wallpaper | – | paints a sample cover, to prove the write path works on this device |
| Restore my wallpaper | – | puts your wallpaper back by hand |

## If it does not work

| symptom | what it is |
|---|---|
| log says `waiting for notification access` | the listener is not bound yet; grant it, then press Check now |
| status says wallpaper write is **BLOCKED** | your OEM is refusing it. **Xiaomi/MIUI, Redmi/HyperOS, OPPO/ColorOS, vivo/OriginOS:** Settings → Apps → Lock Cover → other permissions → *Modify system settings* / *Set wallpaper*. **Huawei/EMUI** is known to allow only the home-screen half for third-party apps. The app's status line is `isSetWallpaperAllowed()`, so it tells you which case you are in |
| Samsung: nothing changes on the lock screen | One UI can keep its own lock-screen image. Check *Settings → Wallpaper and style* (and the lock-screen *lock mode* / *double-tap to sleep* style options on newer One UI) and make sure the lock screen is not locked to a fixed image |
| `no artwork exposed for "..."` | that player publishes no art in its media session and none in its notification, so there is nothing to paint. The app keeps trying (the log shows it). Players that do expose art: Spotify, YouTube Music, Poweramp, AIMP, VLC, musicolet |
| art appears a second or two late | deliberate: the rescan is debounced by 450 ms so metadata is complete before compositing |
| wallpaper did not come back after a crash | press *Restore my wallpaper*; the backup survives until it is used |
| you use a live wallpaper | re-pick it in Settings → Wallpaper (see above) |

## Rebuilding it yourself

**Without Gradle** (needs the Android SDK build-tools + platform, and JDK 17):

```bash
ANDROID_HOME=/path/to/sdk ./build.sh        # -> build/lockcover.apk, signed with a local key
```
`build.sh` is `aapt2 compile` → `aapt2 link` → `javac` → `d8` → add `classes.dex` → `zipalign` →
`apksigner`, then it *verifies* the result: it fails if any expected class is missing from the dex,
if `SET_WALLPAPER` or the listener declaration is missing from the manifest, or if a stray asset
inflated the APK.

**With Gradle / Android Studio:** open this folder, then

```bash
./gradlew :app:assembleDebug          # debug APK
./tools/make-keystore.sh && ./gradlew :app:assembleRelease
```

**Tests** — the parts that are pure logic (playing rule, canvas size, track identity, backup
decision, blur kernel) run on a plain JVM, no emulator:

```bash
ANDROID_HOME=/path/to/sdk ./tools/selftest.sh      # 55 checks
./gradlew :app:testDebugUnitTest                     # same checks through Gradle
```
What they cannot cover here: the actual `WallpaperManager` write, SystemUI's binding of the
listener, and per-OEM behaviour. Those need a phone, which is what *Test wallpaper* and the log
screen are for.

**CI:** `.github/workflows/build-apk.yml` runs both test paths, both builds and the APK verifier on
every push, and uploads the APK as an artifact. Set the `LOCKCOVER_KEYSTORE_B64` /
`LOCKCOVER_STORE_PASS` / `LOCKCOVER_KEY_PASS` secrets for a reproducibly signed release build.

## Legal / practical notes

* Do not put this on an app store as-is: it copies album art into your private wallpaper file, and
  record labels do not love that. Personal use on your own phone is the intent.
* `lockcover.keystore` + `keystore.properties` generated by `tools/make-keystore.sh` are for
  sideloading. Both are git-ignored. For Google Play, create a new key and use Play App Signing.
* Uninstalling the app leaves whatever was last on the lock screen (Android gives no way for an
  uninstalled app to put a wallpaper back). Press *Restore my wallpaper* first if that matters.
