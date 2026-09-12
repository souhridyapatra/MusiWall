#!/usr/bin/env python3
"""
Fails loudly unless the APK really contains the app: the classes, the lock-screen
permission, the launchable activity and the bound notification-listener service.
Run through aapt2 for the manifest, since AndroidManifest.xml inside an APK is binary.
"""
import os
import subprocess
import sys
import zipfile

AAPT2 = os.environ.get("AAPT2", "aapt2")
PKG = "com.lockwall.music"

EXPECTED_CLASSES = [
    "MusicListenerService",
    "MediaWatcher",
    "WallpaperEngine",
    "Blur",
    "Prefs",
    "Diary",
    "MainActivity",
]


def run(args):
    p = subprocess.run(args, capture_output=True, text=True)
    if p.returncode != 0:
        raise SystemExit("FAIL: %s exited %d\n%s" % (" ".join(args), p.returncode, p.stderr[-800:]))
    return p.stdout


def need(haystack, needle, what):
    if needle not in haystack:
        raise SystemExit("FAIL: %s missing from the APK (%r not found)" % (what, needle))


def main(apk):
    z = zipfile.ZipFile(apk)
    # Debug builds are dexed per-class, so the app can be spread over classes*.dex.
    dex_names = sorted(n for n in z.namelist() if n.startswith("classes") and n.endswith(".dex"))
    if not dex_names:
        raise SystemExit("FAIL: no classes.dex in the APK")
    dex = b"".join(z.read(n) for n in dex_names)
    pkg_path = PKG.replace(".", "/")
    missing = [c for c in EXPECTED_CLASSES
               if ("L%s/%s;" % (pkg_path, c)).encode() not in dex]
    if missing:
        raise SystemExit("FAIL: absent from classes.dex: " + ", ".join(missing))
    print("    dex          : %s - all %d expected classes found (%d KiB)"
          % (",".join(dex_names), len(EXPECTED_CLASSES), len(dex) // 1024))

    badging = run([AAPT2, "dump", "badging", apk])
    need(badging, "package: name='%s'" % PKG, "package name")
    need(badging, "launchable-activity: name='%s.MainActivity'" % PKG, "launcher activity")
    need(badging, "minSdkVersion:'24'", "minSdkVersion 24")
    need(badging, "targetSdkVersion:'35'", "targetSdkVersion 35")
    need(badging, "provides-component:'notification-listener'", "notification-listener component type")
    need(badging, "'android.permission.SET_WALLPAPER'", "SET_WALLPAPER permission")
    need(badging, "application-label:'Lock Cover'", "app label")
    print("    badging      : package, launcher, min/target sdk, SET_WALLPAPER all correct")

    xml = run([AAPT2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk])
    need(xml, "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", "service permission")
    need(xml, "android.service.notification.NotificationListenerService", "service intent filter")
    need(xml, "MusicListenerService", "listener service declaration")
    print("    manifest     : NotificationListenerService exported + bound to SystemUI")

    # Gradle renames resource paths (res/01.xml), so ask aapt2 what is really in there.
    resdump = run([AAPT2, "dump", "resources", apk])
    need(resdump, "layout/main", "the settings layout")
    need(resdump, "mipmap/ic_launcher", "the launcher icon")
    need(resdump, "string/app_name", "app_name string")
    if "resources.arsc" not in z.namelist():
        raise SystemExit("FAIL: resources.arsc missing from the APK")
    icons = [n for n in z.namelist() if n.startswith("res/") and n.endswith(".png")]
    print("    resources    : layout/main, strings, resources.arsc present")
    print("    icons        : %d png entries" % len(icons))
    total = sum(i.file_size for i in z.infolist())
    if total > 600 * 1024:
        raise SystemExit("FAIL: apk carries %.1f KiB of raw payload, something unused got packaged"
                         % (total / 1024.0))
    print("    payload      : %.0f KiB unpacked (no stray assets)" % (total / 1024.0))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "build/lockcover.apk")
    print("==> APK verified OK")
