<div align="center">

<img src="docs/assets/logo.svg" width="96" alt="">

# TV LED

**Your Yandex smart lights follow the colors on your TV screen.**

An Android TV app for the LED strip or color bulb you already have in Yandex Smart Home.<br>
No extra hardware, no root. Open source. Built with Claude Code.

[Русский](README.ru.md) · [Install](#install) · [First start](#first-start) · [Settings](#settings) · [How it works](#how-it-works) · [Privacy](#privacy)

<img src="docs/screenshots/1-tv-led.webp" width="880" alt="TV LED on a TV: the live preview glows with the screen's colors, settings on the right">

</div>

## What you get

- **The screen's colors on your lights, live.** A strip behind the TV glows with what's on screen, a couple of
  times a second. Black bars of films are left out, gray scenes turn into a soft warm white.
- **A part of the screen for each light.** The strip takes the whole screen, a lamp on the left the left edge,
  one on the right the right edge, or the top or bottom. Each light can also be dimmer than the others and have
  its own white balance.
- **Dark scenes your way.** *Dim* fades the light with the picture, *Soften* keeps dark scenes glowing,
  *Turn off* switches the lights off on a black screen.
- **Smart pauses.** Switch to a game console on HDMI, and the strip turns to its *Gaming* scene. Turn the TV off,
  and it goes to *Night*. Play video that can't be captured (DRM-protected films and the like), and it goes to the scene you
  picked for that. All scenes are yours to pick (or *Same as on stop*), and the backlight comes back by itself when
  you're back in apps.
- **Puts things back.** Stop the backlight, and the lights return to the color they had, turn off, or keep the
  last color: your choice.
- **The key from your phone.** Scan a QR code on the TV and paste your Yandex token on your phone. No typing
  with the remote (though you can).
- **Works where screen capture is locked.** Yandex TVs have no screen capture permission dialog: there TV LED
  captures the screen through the TV's own debugging bridge, like [scrcpy](https://github.com/Genymobile/scrcpy).
  On other Android TVs it uses Android's standard screen capture.
- **Faster over Matter**, if your light speaks it. Colors go straight to the light over your home network instead
  of through Yandex's cloud: [Matter](#matter-faster-colors) below.
- **Starts with the TV**, if you like, and shows a live preview of the colors it sends.
- **Shows what it sees.** Turn on *Window over the screen* (under *About*), and while the backlight runs a small
  window in a corner over any app (a series, a game) shows the live picture TV LED captures, with the part of the
  screen each light takes its color from, the pause or "Follows the screen", frames a second and how fast the
  lights answer. The remote stays with the app; the colors leave the window's place out. On a Yandex TV TV LED
  allows itself windows over apps through the TV's debugging.
- **Updates itself.** Once a week the APK from the releases looks for a newer release and downloads it; the home
  screen then says so once, and *Updates* (the last row) installs it through Android's installer, which asks first.
  After an update the backlight turns itself back on if it was on.
- **English and Russian**, following the TV's language.

## Screenshots

<img src="docs/screenshots/2-settings.webp" width="880" alt="Settings: what happens on stop, the scenes for HDMI, standby and protected video">
<img src="docs/screenshots/3-connect.webp" width="880" alt="The Yandex key screen with a QR code, and the page it opens on a phone">
<img src="docs/screenshots/4-lights.webp" width="880" alt="The lights screen: each light gets its own part of the screen">

## What you need

- **An Android TV** on Android 8 or newer. Tested on a Yandex TV (YNDX-00092, Android 11).
- **A color light in Yandex Smart Home** (the Дом с Алисой app): an LED strip or a bulb that takes any color.
- **A Yandex OAuth token** with smart home access (`iot:view`, `iot:control`). The phone page shows how to get one
  in a minute, [below](#the-yandex-key) too.
- **On Yandex TVs, network debugging on** (ADB on port 5555): that's how the app reaches the screen there.

## Install

### The easy way: an AI assistant

1. **On the TV**, turn on developer mode: *Settings → Device Preferences → About* → press *Build* 7 times
   (the names differ a little between brands). Then in *Developer options* turn on **USB debugging** (and
   **Network debugging**, if the TV has it). Write down the TV's IP address (*Settings → Network*).
2. **On your computer**, open an AI coding assistant ([Claude Code](https://claude.com/claude-code), Codex or
   another) and say:
   > Install TV LED (github.com/adolfaka/tv-led) on my TV at 192.168.1.50.

   It downloads the code, installs the tools it needs, builds the app, puts it on your TV, and asks before
   anything important. Swap in your TV's IP.
3. **On the TV**, open *TV LED* and go on with [First start](#first-start).

### The ready APK from a USB stick

No computer skills needed:

1. Download `TV-LED.apk` from the [latest release](https://github.com/adolfaka/tv-led/releases/latest) and copy it
   to a USB stick.
2. Plug the stick into the TV and open `TV-LED.apk` in a file manager. If the TV has none, install one from its app
   store (for example *X-plore File Manager* or *File Commander*).
3. The first time, Android asks to allow the file manager to install apps: allow it, then press *Install*.
4. Open *TV LED* and go on with [First start](#first-start). Later versions come by themselves:
   see [Updates](#updates).

### The ready APK with adb

Or install it from a computer with [adb](https://developer.android.com/tools/releases/platform-tools):

```bash
adb connect 192.168.1.50:5555
adb install -r TV-LED.apk
```

### Build it yourself

You need JDK 17 and the Android SDK (platform 35). On a Mac:

```bash
brew install --cask temurin@17 android-commandlinetools android-platform-tools
sdkmanager "platforms;android-35" "build-tools;35.0.0"
git clone https://github.com/adolfaka/tv-led && cd tv-led
./gradlew lintDebug testDebugUnitTest assembleRelease
adb connect 192.168.1.50:5555
adb install -r app/build/outputs/apk/release/app-release.apk
```

Release builds are signed with the debug key unless you add your own: copy
[`keystore.example.properties`](keystore.example.properties) to `keystore.properties` and fill it in.

The first build downloads the [Matter SDK](https://github.com/project-chip/connectedhomeip), prebuilt for 32- and 64-bit ARM
(13 MB, from this repository's release [`matter-1.6.1.0-2`](https://github.com/adolfaka/tv-led/releases/tag/matter-1.6.1.0-2)),
and checks its SHA-256. To build the SDK yourself instead, see [`tools/build_matter.sh`](tools/build_matter.sh), then
build the app with `-PmatterLocal`.

## First start

Choose *Yandex key* for lights in Yandex Smart Home. On supported TVs, *Matter without Yandex* lets you pair a new light over Bluetooth with its setup code and Wi-Fi password. Press Back after choosing lights, then start the backlight. *Skip setup* opens the home screen for this session.

For Yandex Smart Home, follow these steps.

1. **The key.** *Yandex key* → scan the QR code with your phone, paste the token on the page that opens and press
   *Send to the TV*. The TV checks it with Yandex and says how many color lights it found.
2. **The lights.** *Lights* → OK adds a light to the backlight, ◀ ▶ picks the part of the screen it follows.
3. **Turn it on.** *Turn on the backlight*. On a Yandex TV, the TV asks *Allow USB debugging?* for TV LED the
   first time: tick *Always allow* and accept. On other TVs, Android asks whether to allow screen capture.

### The Yandex key

1. Open [oauth.yandex.ru/client/new](https://oauth.yandex.ru/client/new), platform *For API access or debugging*.
2. Under access, pick *Smart Home*: `iot:view` and `iot:control`. Create the app.
3. Open `https://oauth.yandex.ru/authorize?response_type=token&client_id=<its ClientID>` and copy the token
   Yandex shows. The phone page does step 3 for you: paste the ClientID there and press *Get the token*.

## Settings

The settings are the same for all the chosen lights (a light's own brightness and white balance are on its card,
in *Lights*). Each row shows what it gives: a small glow of the light, the
brightness range, a fade or a motion, or the scene playing. Change a scene with ◀ ▶ and the lights play it
for 10 seconds; change a brightness, the saturation, the white balance or the speed while the backlight is off and
they show it on a sample color for a few seconds. Then they go back as they were.

| Setting | What it does |
|---|---|
| Brightness | The range the lights use, as *min–max %*. OK opens *Minimum* (dark scenes), *Maximum* (bright scenes) and *At night*. |
| Dark scenes | *Dim*, *Soften* or *Turn off* on a black screen. |
| Brightness › At night | At night the lights are no brighter than 70, 50, 30 or 15%. *Night: from* / *until* set the hours (23:00 to 7:00 by default). *Off* by default. |
| Saturation | ×0.8 to ×2.0: higher makes colors richer. |
| White balance | Warmer or cooler, 3 steps each way: if white looks bluish on your lights, go warmer. |
| Screen zones | Press OK, choose a light and use ◀ ▶ to change its zone. The preview highlights the sampled area even with the backlight off. |
| Profile | Cinema, Games, Sport, Night or Vivid. Custom restores your brightness range, saturation and reaction. Editing these saves a new Custom profile. |
| Reaction | Fast, Normal, Adaptive or Smooth. Adaptive responds quickly to cuts and smooths smaller changes. |
| Soften flashes | Holds sudden increases in brightness for 0.2 seconds. Off by default. |
| Sleep timer | While running, choose 15, 30, 60 or 90 minutes. Screen colors dim over the last 30 seconds. At expiry all selected lights turn off, even during a pause. Stopping manually cancels the timer. |
| On stop | *Restore* the lights, *Turn off* or *Keep color*. |
| On an HDMI input | The scene while an HDMI input is on screen. *Gaming* by default. |
| When the TV sleeps | The scene while the TV is off. *Night* by default. |
| On protected video | The scene while an app's video can't be captured: DRM (after 1 s of black frames on a Yandex TV, 10 s elsewhere) or video that capture would freeze (at once). *Night* by default; *Like dark scenes* means no pause. |
| Apps | A scene of its own for an app: while it's on screen the backlight pauses on that scene (VK Video on *Romance*, say) and doesn't capture the screen at all. Only on TVs where capture goes through the TV's debugging (Yandex TVs). |
| Start with the TV | Turns the backlight on after the TV starts (on TVs with a screen capture dialog it needs *Display over other apps*). |
| Updates | The version, and what the last check found. OK installs a downloaded update, or checks right away. |

The scenes in the list are the ones a Yandex LED strip accepts. A light that lacks the chosen one (and gets its
colors through Yandex's cloud) does what *On stop* says during that pause; the row's hint names such lights.
A light on Matter plays TV LED's own version of the scene instead.

### Updates

Once a week the APK from the [releases](https://github.com/adolfaka/tv-led/releases) looks for a newer release and
downloads it; the home screen then says so once, and *Updates* (the last row of the settings) installs it through
Android's installer, which asks first (and, the first time, asks to allow TV LED to install apps). OK on *Updates*
also checks right away. The download must come from this repository's releases, match the size and SHA-256 GitHub
lists, be newer, and be signed with the project's key. A build you made yourself checks only when you press
*Updates*, and only says when a new version is out: build it again to update.

Installing an update restarts the app; if the backlight was on, it turns itself back on.

### Matter: faster colors

Yandex lights take commands only through Yandex's cloud, a couple of times a second at best. A light that also
speaks [Matter](https://csa-iot.org/all-solutions/matter/) over Wi-Fi (the Yandex LED strip does) can take its colors
from the TV directly, over your home network: they change sooner and more smoothly, about four times a second. Scenes and whites still go
through Yandex, and if the light doesn't answer over Matter, colors go through the cloud for 30 seconds.

TV LED becomes one of the light's Matter admins; the light stays in Yandex with its scenes. Yandex can't open a
pairing window for another app, so TV LED adds the light itself, over Bluetooth, and then gives Yandex a code:

1. In *Дом с Алисой*, delete the light, then reset it, as its manual says.
2. On the TV: *Lights* → *New light over Bluetooth* → *Start*. Scan the QR code with a phone to send the light's
   Matter code and your Wi-Fi (2.4 GHz) to the TV, or type them with the remote. TV LED finds the light, gives it
   the Wi-Fi and joins it (up to three minutes).
3. Add the light to Yandex with the code TV LED shows (*Add device* → *Matter*). Once it shows up in Yandex, pick it
   in the list: from then on it's one light, in Yandex and on Matter.

A light that another Matter app already controls (Google Home, Apple Home, Home Assistant) joins with an 11-digit
code from that app's pairing window: the light in *Lights* → *Connect over Matter…*. Each light's card shows both
connections and lets you choose how colors and pause scenes go; *Code for another app* opens a window from TV LED
for 15 minutes.

TV LED trusts the code you typed and doesn't check the light's maker certificate (it has no list of them). Matter
needs a TV with an ARM processor (nearly all of them); elsewhere TV LED shows no Matter options.

## What it can't do

- **It's as fast as the cloud**, unless the light is on [Matter](#matter-faster-colors). Yandex lights are controlled
  through Yandex's servers, so colors change a couple of times a second, not every frame. Great for mood, not for
  strobe effects.
- **No colors from HDMI or protected video.** The TV doesn't pass an HDMI picture (a console, a set-top box) or
  DRM-protected video (some films in streaming apps) to screen capture. On HDMI the strip turns to the
  scene you picked; on protected video it does too, and the backlight comes back as soon as a picture does. On a
  Yandex TV, TV LED sees the protected video itself (Apple TV and the like), so the scene comes on a second into
  the film, even with the player's buttons on screen; menus with a preview playing behind them keep their colors.
  Elsewhere it waits for 10 seconds of fully black frames.
- **No colors from video that capture would freeze** (VK Video on Yandex TVs). Its video goes from the chip's
  decoder straight to the screen, and any capture (ours, a screenshot, a screen recording) stops it. TV LED spots
  such video itself (`uvm-dma` in `dumpsys SurfaceFlinger`): as soon as a player gets its video surface ready, about
  2 s before the first frame, it stops the capture and turns on the *On protected video* scene; the backlight comes
  back about 4 s after the video is gone. The capture also rests for those 2–3 s at the start of video that turns out to be
  fine. In *Apps* such an app can get a scene of its own.
- **SmartTube: turn on its Ambilight fix.** Out of the box its video freezes too. In SmartTube open *Settings →
  Player → Developer options* and turn on *Ambilight/Aspect ratio/Video scale/Screenshots fix*: the app then draws
  video itself, it plays smoothly and its colors reach the lights. If 4K or 60 fps stutters after that, pick 1080p.
- **VLC: turn off hardware acceleration and watch in 1080p.** Out of the box VLC (also as the player of other apps,
  Soap4u for one) sends its video to the chip's decoder, so the strip keeps the *On protected video* scene. In VLC
  open *Settings → Video → Hardware acceleration* and pick *Disabled*: VLC then draws video itself and its colors
  reach the lights. The TV's processor decodes it then, and it can't keep up with 4K (the video stutters and
  freezes), so pick 1080p in the app you watch from. For 4K, set the acceleration back to *Automatic*.
- **Yandex Smart Home lights only.** Other systems (Philips Hue, Home Assistant, WLED) aren't supported yet.

## How it works

- **Capture.** On Yandex TVs the app connects to the TV's own ADB (`127.0.0.1:5555`, with its own key: that's the
  *Allow USB debugging?* prompt) and starts a small process from its own APK with shell rights. That process
  mirrors the screen into a 160×90 surface, as scrcpy does, and streams the frames back. Elsewhere it's Android's
  `MediaProjection`.
- **Color.** Each zone's color is a weighted average where vivid pixels count most, so a dark blue night sky stays
  blue and gray walls don't wash it out. Frames are smoothed, and a command only goes out when the color changed
  enough to be seen.
- **Pauses.** Every 2 seconds the app asks which input is on: a Yandex TV's firmware answers directly (and the
  screen isn't captured while an HDMI input is on), other TVs through `dumpsys tv_input`. On HDMI it pauses and
  sends the HDMI scene. Every 0.5 seconds `dumpsys SurfaceFlinger` tells about the video on screen (see above), and,
  when some app has a scene in *Apps*, `dumpsys activity activities` tells which app is on screen; the screen isn't
  captured while that app is on it. Screen on and off come from Android's broadcasts.
- **Lights.** Commands go to the [Yandex Smart Home API](https://yandex.ru/dev/dialogs/smart-home/doc/concepts/platform-protocol.html)
  (`api.iot.yandex.net`); colors for a light on Matter go to it directly, through the
  [Matter SDK](https://github.com/project-chip/connectedhomeip)'s Android controller (Level Control and Color Control
  commands with a transition, so the light fades between colors itself).

| File | What it is |
|---|---|
| [`AmbientService.kt`](app/src/main/java/io/tvled/service/AmbientService.kt) | The backlight: capture, pauses, commands |
| [`ShellCapture.kt`](app/src/main/java/io/tvled/capture/ShellCapture.kt), [`Grabber.kt`](app/src/main/java/io/tvled/grabber/Grabber.kt) | Capture through the TV's own ADB |
| [`ScreenCapture.kt`](app/src/main/java/io/tvled/capture/ScreenCapture.kt) | Capture through MediaProjection |
| [`HdmiDetector.kt`](app/src/main/java/io/tvled/capture/HdmiDetector.kt) | Is an HDMI input on screen |
| [`ColorEngine.kt`](app/src/main/java/io/tvled/engine/ColorEngine.kt) | Frames to colors |
| [`YandexIot.kt`](app/src/main/java/io/tvled/yandex/YandexIot.kt) | The Yandex Smart Home API |
| [`LightSender.kt`](app/src/main/java/io/tvled/service/LightSender.kt) | Which commands go over Matter, which through Yandex |
| [`MatterLink.kt`](app/src/main/java/io/tvled/matter/MatterLink.kt), [`Commissionable.kt`](app/src/main/java/io/tvled/matter/Commissionable.kt) | Matter: joining a light, its colors, sharing it |
| [`KeyPage.kt`](app/src/main/java/io/tvled/keypage/KeyPage.kt), [`Html.kt`](app/src/main/java/io/tvled/keypage/Html.kt) | The key from a phone |
| [`Updates.kt`](app/src/main/java/io/tvled/update/Updates.kt) | Updates from GitHub's releases |
| [`ui/`](app/src/main/java/io/tvled/ui) | The TV screens |
| [`tools/make_icons.py`](tools/make_icons.py) | The icon, the banner and the logo |
| [`tools/build_matter.sh`](tools/build_matter.sh) | Builds the Matter SDK for the app |
| [`tools/videolab.py`](tools/videolab.py), [`videolab/`](videolab) | A test stand: which ways of playing video the capture can read or freezes |

## Troubleshooting

- **"No access to the TV's debugging".** Turn on USB debugging (and Network debugging) on the TV. If the TV doesn't
  listen on port 5555, connect it once by USB and run `adb tcpip 5555`. If you declined *Allow USB debugging?*,
  turn the backlight off and on to be asked again.
- **"Yandex rejected the key".** The token expired or was revoked: add a new one in *Yandex key*.
- **The lights don't react.** Turn on *Window over the screen*: it names the pause, and says whether the capture
  gets a picture at all. For more, see the log: `adb logcat | grep -E "Ambient |AmbientService|ShellCapture"`.

## Privacy

No accounts of ours, no analytics, no tracking. The app talks only to Yandex (`api.iot.yandex.net`), to the lights
you linked over Matter (on your home network; the keys of TV LED's Matter network stay on the TV) and, once a
week and when you press *Updates*, to GitHub (`api.github.com`, for this repository's latest release; nothing about
you is sent). Your token
stays on the TV, encrypted with an Android Keystore key. The key page works only on your home network, at a random
address, for 5 minutes, and closes after the first accepted key. It is plain HTTP inside your home network (a
TV can't have a certificate phones trust), so open it on your own Wi-Fi, not on a guest or public one. Screen frames never leave the TV: only the
resulting colors go to Yandex. *Window over the screen* keeps one small frame in memory, and only while the
backlight is on.

## Credits

- Built with [Claude Code](https://claude.com/claude-code).
- The TV's own ADB through [dadb](https://github.com/mobile-dev-inc/dadb) (Apache 2.0); the mirroring trick from
  [scrcpy](https://github.com/Genymobile/scrcpy) (Apache 2.0). QR codes by [ZXing](https://github.com/zxing/zxing)
  (Apache 2.0). Matter through the [Matter SDK](https://github.com/project-chip/connectedhomeip) (Apache 2.0).
- The banner's lettering: [Space Grotesk](https://fonts.google.com/specimen/Space+Grotesk) (SIL OFL 1.1).
- Not affiliated with Yandex, Philips or Sony. Yandex, Alice and PlayStation are trademarks of their owners;
  Ambilight is a trademark of Philips.

## License

[MIT](LICENSE). Fork it, change it, ship it.
