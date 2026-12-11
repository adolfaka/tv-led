# TV LED: notes for AI assistants

An Android TV app that makes Yandex Smart Home lights ("Дом с Алисой", the Yandex IoT API) follow the colors on
the TV screen. Kotlin, Jetpack Compose for TV, built with Gradle. The UI is in English and Russian
(`res/values`, `res/values-ru`): add every new string to both.

The person you're helping may not be technical. Keep it short and friendly, say what you're about to do on their
TV before you do it, and let them do the taps on the TV.

## Always

- Never commit a Yandex token, `keystore.properties`, `*.jks`/`*.keystore` or `CLAUDE.local.md`. The token lives
  only in the app, encrypted with an Android Keystore key.
- Never confirm the TV's system dialogs (*Allow USB debugging?* and the like) with `adb shell input`: the person
  does that on the TV.
- Don't change the TV's settings (picture, sound, network, language, inputs).
- Keep `README.ru.md` in step with `README.md`.
- Before you push, run `./gradlew lintDebug testDebugUnitTest assembleRelease` (the same as
  `.github/workflows/check.yml`). Lint fails on any warning; what it skips and why is in `app/lint.xml`.

## Build and install

```bash
./gradlew lintDebug testDebugUnitTest assembleRelease        # JDK 17; R8 on
adb connect <TV IP>:5555
adb install -r app/build/outputs/apk/release/app-release.apk
```
Release builds are signed with the key from `keystore.properties` (see `keystore.example.properties`), or with the
debug key when that file is missing. Installing kills the app's process; if the backlight was on, `UpdateReceiver` (`MY_PACKAGE_REPLACED`) turns it
back on (`AmbientService.wasRunning`).
Versions: AGP 9.5.3 (Kotlin built in: only the Compose compiler plugin is applied), Gradle 9.9.3, Kotlin 2.5.0,
Compose BOM 2024.10.01, tv-material 1.1.0, dadb 2.0.0, minSdk 26.
Icons and the banner are drawn by `tools/make_icons.py`; slides for presentations by `promo/make_promo.py`.
`videolab/` is a test stand, never released (`io.tvled.videolab`): it plays a clip in a SurfaceView, a TextureView or
a secure SurfaceView; `tools/videolab.py` runs it on a TV and measures the layer, frame rates and what the grabber
sees (`./gradlew :videolab:assembleDebug`, then `python3 tools/videolab.py -s <TV IP>:5555 [L1 …]`).

## Releases

Every release is built on GitHub and lands in Releases as `TV-LED.apk` (`.github/workflows/release.yml`). First
write the version's section in `CHANGELOG.md` (English, then Russian): it becomes the release notes. Then push a tag
`vX.Y.Z`, or run the *Release* workflow on GitHub with the version. The version goes into the APK
(`-PappVersion=X.Y.Z`, versionCode `X*10000+Y*100+Z`), so each release must be higher than the last. The APK is
signed with the release key from the repository's secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
`KEY_PASSWORD`): never change that key, or installed copies can't update.
In-app updates (`update/Updates.kt`) download a release only into an APK whose signing certificate is
`Updates.RELEASE_CERT` (its SHA-256, as `apksigner verify --print-certs TV-LED.apk` prints it). It is the
release key's: it changes only with the key, which must never change.
A local build is 1.0.0 (versionCode 10000) unless you pass `-PappVersion`: on a TV that has a newer release, build
with a version above it, or `adb install` refuses the downgrade.

## Architecture (`app/src/main/java/io/tvled`)

- `service/AmbientService`: the foreground service. Capture → `engine/ColorEngine` → `yandex/YandexIot.send`.
  Pauses on screen off and on an HDMI input; while paused the lights get the scene from the settings
  (*On HDMI*: Gaming by default, *When the TV sleeps*: Night) or do what *On stop* says
  (restore / turn off / keep).
- `capture/ShellCapture` + `grabber/Grabber`: **the main path on Yandex TVs**. The app connects to the TV's own
  adbd (127.0.0.1:5555, the dadb library, its key in `filesDir/adb`) and runs `Grabber` through `app_process` with
  shell rights; it mirrors the screen (hidden `SurfaceControl`, as scrcpy does) at 160×90 and streams RGBA frames.
- `capture/ScreenCapture`: MediaProjection, for ordinary Android TVs (picked automatically).
- `capture/ForegroundApp`: the app on screen (`dumpsys activity activities`, `mResumedActivity`), polled every
  0.5 s when any app has a scene in *Apps* (`Settings.appScenes`); such an app pauses the backlight and holds the
  capture (`ShellCapture.hold`): any capture freezes video that the chip's decoder draws (VK Video;
  SmartTube until its *Ambilight… fix* (TextureView) is on: then its video is captured and plays smoothly).
- `capture/VideoPlane`: video that any capture would freeze, from `dumpsys SurfaceFlinger` every 0.5 s
  (`--list` first, ~40 ms; the full dump, ~150 ms, only while a `SurfaceView` exists). `uvm-dma` with no secure
  `SurfaceView` → OPEN: the capture is held and the *On protected video* scene plays. A non-secure `SurfaceView`
  without a buffer → PENDING: the capture is held until its first frame shows the kind (a player makes its surface
  ~2.5 s before the frame, and `uvm-dma` comes with the frame: too late to stop the capture then). The capture also
  waits for the first check at start and after the TV wakes, and after video it comes back only after 4 s without
  one: VK Video takes its surface away and makes a new one ~2 s later (preview → film). `uvm-dma` under a secure
  `SurfaceView` with a buffer (flags `0x82`: Apple TV) → SECURE: no hold (it doesn't freeze), but the protected pause
  comes after 1 s of black frames instead of 10, and a few marks may touch the sides then (Apple TV's trailers put
  a button in a corner). SECURE alone isn't a pause: Apple TV plays such previews behind its menus, which keep
  their colors. MediaSession can't tell them apart (Apple TV says "playing" for previews too). The full dump every
  0.5 s doesn't make SurfaceFlinger show frames late (measured with `videolab`, 30 fps): no need to poll less.
- `capture/HdmiSource`: the active input read in-process from the Yandex firmware's source-info provider
  (`content://com.yandex.tv.source_info`, guarded by `yandex.tv.permission.ACCESS_TV_SOURCE`, which the app holds —
  a `normal` permission). `getActiveSessionSourceInput` gives the current source's type (1007 = HDMI) and id; the
  `input/hdmi` list turns the id into a name. While it says HDMI the capture is held, and HDMI lasts only while the
  TV's input player (`com.yandex.tv.live`) is on screen: a press of *Home* ends it at once. It names the input
  6–8 s after the switch (that's when the pause comes). Returns null on a TV without the provider, then the caller
  falls back to:
- `capture/HdmiDetector`: parses `dumpsys tv_input`; the main TIF session on a hardware HDMI port → pause. Its
  session outlives the input, so there the capture keeps running on HDMI: 3 s of a picture mean apps again.
- `keypage/KeyPage` + `Html`: the token from a phone. A QR code → a temporary page on the LAN (random path,
  5 minutes, one accepted key). The page follows the TV's language (English or Russian).
- `update/`: updates from GitHub's releases (`releases/latest`, asset `TV-LED.apk`, its size and SHA-256 from
  GitHub, a newer version, `RELEASE_CERT`). `UpdateJob` checks weekly; *Updates* on the home screen checks or
  installs through `PackageInstaller` (Android asks first); `UpdateReceiver` takes the installer's answer and
  `MY_PACKAGE_REPLACED`. The log tag is `Updates`.
- `matter/MatterLink` + `service/LightSender`: Matter. TV LED joins a light as one more admin (an 11-digit code from
  another admin's pairing window), then colors and "off" go to it over the LAN (Level Control + Color Control with a
  transition); scenes and whites stay with Yandex, a light that fails goes through Yandex for 30 s. The SDK
  (v1.6.1.0, armeabi-v7a and arm64-v8a) is downloaded by the `fetchMatter` Gradle task from the release `matter-1.6.1.0-2`
  into `app/matter` (ignored by git); `tools/build_matter.sh` builds it, `-PmatterLocal` uses a local build. A new
  SDK build: a new archive, a new release tag, a new URL and SHA-256 in `app/build.gradle.kts`.
- `service/Overlay` + `Sight`: *Window over the screen*: a small copy of the captured frame twice a second, frames
  a second and how long Matter and Yandex took, in a corner over every app while the backlight runs
  (`TYPE_APPLICATION_OVERLAY`, `FLAG_SECURE`: the capture sees it black, `ColorEngine.hidden` leaves its place out
  of the colors and of "empty", and its own picture draws that place as the window). On a Yandex TV the service
  allows it with `appops set … SYSTEM_ALERT_WINDOW allow` over its own debugging connection. While it's shown
  `adb shell screencap` gives an empty file (a secure window): take screenshots with it off.
- `ui/`: Compose for TV. The home screen with a live preview, the key screen, the lights screen.

## Not obvious (checked on a Yandex TV YNDX-00092, Android 11)

- Yandex's firmware has **no** `MediaProjectionPermissionActivity`, so standard capture is impossible.
  `Intent.resolveActivity` lies for an explicit component: check with `PackageManager.resolveActivity`.
- The app's ADB key is confirmed once by the person (*Always allow*); port 5555 survives a restart there.
- New frames only come when the picture changes: "dark" and "empty" are judged by the content of the last
  frame, not by the time since the last frame (otherwise a still screen looks dark).
- An HDMI input and DRM-protected video never reach the capture: the frames are fully black. So does video on the
  chip's video plane (`uvm-dma` in `dumpsys SurfaceFlinger`: VK Video, SmartTube by default), and capturing it freezes it.
- Subtitles over protected video do reach it (Apple TV draws them in a layer of its own): black with a little
  text off the sides still counts as empty (`FrameAnalyzer.empty`), or each subtitle would end the pause.
- What freezes, measured with `videolab` (decoder → SurfaceView, `uvm-dma`): **HEVC, VP9 and AV1** stop for good
  about a second into any capture (the decoder renders nothing more, the mirror too, even after the capture ends:
  the player must be restarted); **H.264** plays on, at 1080p and 4K, but the capture gets only an even (6, 6, 6).
  Either way no colors, so `VideoPlane` holds the capture on any `uvm-dma`. A TextureView is captured in color and
  never freezes, at 4K too; a secure SurfaceView doesn't freeze and comes out pure black. The freeze shows in
  `dumpsys SurfaceFlinger --latency '<the SurfaceView's layer>'` (no new frames); the hardware composer's table
  doesn't change (the video stays on `HwcVideo`).
- `screencap` refuses the whole screen while secure video plays (an empty file). To see what TV LED sees, run its
  `Grabber` from the APK yourself (`CLASSPATH=<pm path io.tvled> app_process / io.tvled.grabber.Grabber 160 90 6`
  over `adb exec-out`): fine on secure video, but never while video on the video plane plays (it would freeze).
- The Yandex LED strip's scenes: candle, christmas, fairy, gaming, miracle, night, northern, party, reading,
  romance, snake. It refuses `sunset` (HTTP 400). Each light's list goes to the log at start: `lamp …: scenes=[…]`.
- Yandex reports a scene as an object `{"id":"gaming"}` and accepts it as a string `"gaming"`.
- Android's regex engine (ICU) is stricter than the JVM's: escape a lone `}`, or tests pass on a Mac and fail on
  the TV.
- Matter on Android 11: NsdManager can't browse a DNS-SD subtype (that needs Android 14), so the SDK's own discovery
  of a pairing window never finds it. `Commissionable.kt` browses all of `_matterc._udp`, matches the TXT `D`
  (discriminator) and pairs by address. Attestation always fails (the SDK's test trust store has no vendors' PAAs):
  the delegate gets a null `AttestationInfo` and goes on, from the main thread, not from the callback.
- Yandex can't open a Matter pairing window for another app: TV LED adds a reset light itself over Bluetooth
  (`matter/Ble.kt`, `commissionNew`), then opens a window for Yandex.
- On this TV only system processes reach the log (`persist.logd.filter`): TV LED's own lines don't show in
  `adb logcat`. Don't change that setting; read the screen instead (`adb shell uiautomator dump`).
- The TV's input can't be switched from `adb shell` (it needs `yandex.tv.permission.ACCESS_TV_SOURCE`). That
  permission is `normal`, though, so the app itself declares it and is granted it at install; it opens the
  read-only source-info providers (`com.yandex.tv.source_info`, `com.yandex.tv.services.platform.source_info`),
  which report the active input. Reading the input ≠ switching it; switching still needs a system signature.

## Checking on a device

- A light's state: `GET https://api.iot.yandex.net/v1.0/devices/<id>` with `Authorization: Bearer <token>`
  (ask the person for the token; never save it).
- The log: `adb logcat | grep -E "Ambient |AmbientService|ShellCapture"`: phases, pauses, Yandex errors.
  Protected video logs `pause: protected video` and `resume after protected video`. A pause logs `pause scene: <id>`, then `pause scene sent`, `pause scene failed` or `pause scene timed out`.
