# Building Xave

How to build, install, and test the Android app. For what the app does and how
to use it, see the [main README](../README.md).

## Build and install

1. Install Android Studio and open this `android` folder as the project.
2. In SDK Manager, install Android SDK Platform 35 and accept the SDK licenses.
3. Let Gradle sync, then select your device and click Run.

For a command-line build, set `JAVA_HOME` to a JDK from 17 through 23 (this
Gradle version doesn't run on newer ones) and `ANDROID_HOME` to your Android SDK
folder, then run from this directory:

```bash
./gradlew assembleDebug
```

On Windows, use `gradlew.bat assembleDebug`. The first build downloads Gradle
and the Android build plugin.

The APK is `app/build/outputs/apk/debug/app-debug.apk`. Copy it to your Android
device and open it to install, allowing installation from that source when
prompted. Or enable USB debugging, connect the device, approve the computer,
and use the Android SDK's `adb` command:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Builds use the standard local debug signing key. If `.local/debug.keystore`
already exists, Gradle uses it so updates can retain an existing installation.
Keep that key private. Installing a build signed with a different key requires
uninstalling the previous app, which removes its saved library.

## Tests

Renderer, storage, and image download tests run on your computer, without a
device:

```bash
./gradlew test
```

For capture checks, install Python 3 and run:

```bash
python3 tests/build_test_page.py
```

Open `app/build/capture-tests.html` in a browser to see the results. CI runs the
same page in headless Chrome.

To see what a change to `capture.js` does to real pages, compare it with the
version on `main`. This needs Node 22 or later and Chrome:

```bash
git show origin/main:android/app/src/main/assets/capture.js > /tmp/main.js
node tests/compare_pages.mjs /tmp/main.js app/src/main/assets/capture.js urls.txt
```

`urls.txt` holds one address per line. The first run loads each page from the web
and saves a copy in `~/.cache/xave-pages`. Later runs read the copies without
using the network. A page whose copy captures differently from the live page is
loaded live every time. Delete the folder to save the pages again.

It lists each page whose capture changed, with the text blocks lost and gained.
It ignores sign-ins, so it can't check pages that need one.

For release builds, see [RELEASING.md](../RELEASING.md).
