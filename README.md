# FScreen

**THIS IS VERY SLOW AND BAD BUT IT IS SOMETHING. If you can create any improvements they will be welcomed**

> **AI-generated.** This app was written by an AI agent (SubQ Savant, running
> in OpenCode) and has not been through human code review or a security audit.
>
> **Laggy.** FScreen does not mirror in real time. It captures and re-encodes
> your screen into a live video stream, so expect several seconds of delay
> between the phone and the receiver. It is fine for watching, slides and
> demos, not for gaming or anything interactive.

A minimal Android screen caster for FCast receivers: share the whole screen or a
single app, with audio, and control it from Quick Settings tiles.

> **Trademark notice:** FScreen is an independent community implementation of
> the FCast protocol. It is not affiliated with FUTO. FCast is a registered
> trademark of FUTO. The app does not use the FCast logo and is not named after
> the FCast product.

The app captures your screen, encodes it to H.264/AAC, muxes it into a live
MPEG-TS stream, serves that stream over your LAN, and tells the receiver to play
the URL. It speaks both FCast transports:

- **FCast v3** (JSON): used by the Kodi FCast receiver add-on.
- **FCast v4** (FlatBuffers over pinned TLS 1.3): used by v4 receivers that
  advertise a certificate fingerprint over mDNS.

The transport is chosen automatically from what the receiver advertises.

## Receiver compatibility

| Receiver | Protocol | How FScreen casts |
| --- | --- | --- |
| Kodi + FCast receiver add-on (`service.fcast.receiver`, v3) | 3 | `Play` with the live MPEG-TS URL |
| FCast v4 receivers (desktop receiver, etc.) | 4 | `Load` of the live MPEG-TS URL over pinned TLS |

FCast v4's WebRTC *mirroring* session is not used; this app always drives the
receiver's normal media player with a live stream. That is what makes it work
with Kodi's add-on, which only implements media playback.

## Features

- Entire-screen or single-app capture (single app requires Android 14+; the app
  is picked in the system dialog).
- Audio from app playback (`AudioPlaybackCapture`), the microphone, or off.
- Stream tuning: quality (Auto, 144p–1080p), frame rate (Auto, 15/24/30/60 fps)
  and a catch-up toggle. Auto starts at 480p30 and steps the quality down
  (360p, then 144p) if the receiver falls behind. Catch-up drops frames to stay
  live; it is off by default because it can cause visible tearing on some
  receivers.
- Phone media audio is muted while casting app audio, and restored when the
  cast ends.
- mDNS receiver discovery, a /24 network scan for receivers that don't advertise
  over mDNS, plus manual IP entry (Kodi's address can always be added by hand).
- Favorites (renamable) and a "most recent receiver" shortcut.
- One main Quick Settings tile (cast/stop, auto-connects to the recent receiver)
  and up to four favorite tiles, enabled as favorites are added.
- No accounts, no cloud, no analytics: everything stays on the LAN.

## Running and testing locally

### Prerequisites

- JDK 17 or newer.
- Android SDK with platform 37 and build-tools 36.0.0:

  ```bash
  sdkmanager "platform-tools" "platforms;android-37.0" "build-tools;36.0.0"
  ```

- Point the build at the SDK. `local.properties` is gitignored and machine
  specific:

  ```bash
  echo "sdk.dir=$HOME/Android/Sdk" > local.properties
  # or: export ANDROID_HOME=$HOME/Android/Sdk
  ```

- Optional: a phone with USB debugging, or an emulator, to run the app.

### Build and install

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/fscreen.apk
```

Without adb, copy `fscreen.apk` to the phone and install it manually (allow
installing unknown apps for the file manager you use).

### Run the tests

```bash
./gradlew :app:testDebugUnitTest
```

The HTML report is at `app/build/reports/tests/testDebugUnitTest/index.html`.

What is covered:

- `TsMuxerTest` - TS packet layout, PAT CRC, PES splitting, ADTS headers.
- `TsMuxerFfmpegTest` - real H.264/AAC muxed to TS, then demuxed and decoded
  by ffmpeg (skipped when `ffmpeg`/`ffprobe` are not installed).
- `FcastV3ClientTest` - version handshake, `Play`, and ping/pong against a mock
  Kodi receiver.
- `FcastV4MessagesTest` - v4 FlatBuffer `Load` and sender-introduction round
  trips.
- `LiveHttpServerTest` - live TS bytes served over HTTP.

### Lint

```bash
./gradlew :app:lintDebug
```

### Coverage and license gates

CI enforces both of these; they run locally the same way:

```bash
./gradlew :app:jacocoDebugCoverageVerification   # >= 90% line coverage
./gradlew :app:verifyLicenses                    # permissive licenses only
```

The coverage gate covers the protocol clients, the TS muxer, the data model
and the live-stream/HTTP server. UI, tiles, the foreground service and the
capture pipeline need a device, so they are exercised manually rather than by
JVM unit tests. The license gate checks every dependency shipped in the release
APK against an allowlist (Apache, MIT, BSD-3-Clause).

### Continuous integration

`.github/workflows/ci.yml` runs on every push to `main` and every pull request:

- builds the debug APK,
- runs all unit tests,
- runs Android lint,
- enforces the 90% coverage gate,
- enforces the license allowlist,
- scans the repository for secrets with gitleaks.

All tooling used is free and open source (Gradle, Android Gradle Plugin,
JaCoCo, gitleaks, GitHub Actions).

### Optional emulator

```bash
sdkmanager "emulator" "system-images;android-36;aosp_atd;x86_64"
avdmanager create avd -n fscreen -k "system-images;android-36;aosp_atd;x86_64"
emulator -avd fscreen
```

Headless emulators often cannot produce MediaProjection video frames, so test
capture on a real device.

### Manual cast test

1. Run the FCast receiver add-on in Kodi.
2. Open FScreen, tap **Scan** (or **Add** the Kodi IP), select the receiver and
   tap **Cast**.
3. Accept the screen-capture consent dialog.
4. Kodi should start playing the live stream. Expect several seconds of
   latency - see the note at the top of this README.

## Signing a release build

The debug APK is signed with a throwaway debug key and is not suitable for
distribution.

### 1. Create a keystore (once)

Keep it outside the repository and back it up. Losing it means you can no
longer update the app under the same package name.

```bash
mkdir -p ~/.keystores
keytool -genkeypair -v \
  -keystore ~/.keystores/fscreen-release.jks \
  -storetype PKCS12 \
  -alias fscreen \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=FScreen, O=FScreen, C=US"
```

When asked for the key password, press RETURN to reuse the keystore password.
With PKCS12, using one password for both is the simplest setup and the build
supports it.

### 2. Provide the credentials

Either export them (for example from `~/.bashrc`):

```bash
cat >> ~/.bashrc <<'EOF'

# FScreen release signing
export FSCREEN_KEYSTORE=$HOME/.keystores/fscreen-release.jks
export FSCREEN_KEYSTORE_PASSWORD=your-password
export FSCREEN_KEY_ALIAS=fscreen
EOF
source ~/.bashrc
```

`FSCREEN_KEY_PASSWORD` is optional: when unset, the keystore password is used.

Note that `~/.bashrc` is only read by interactive bash shells. Builds started
from Android Studio or a launcher may not see the exports - use
`keystore.properties` there instead, or set the variables in the terminal that
runs Gradle. After changing them, run `./gradlew --stop` so the Gradle daemon
picks up the new environment.

Or create `keystore.properties` in the project root (gitignored):

```properties
storeFile=/home/you/.keystores/fscreen-release.jks
storePassword=your-password
keyAlias=fscreen
keyPassword=your-password
```

### 3. Build the release APK

```bash
./gradlew :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/fscreen.apk`. Release builds
have R8 minification and resource shrinking enabled.

If the credentials from step 2 are available, the APK is signed with your
keystore. If they are not, Gradle still builds the APK, but it is **unsigned** -
`apksigner verify` reports `DOES NOT VERIFY`, and it cannot be installed. That
is still useful to check that the release build compiles.

Verify a signed APK:

```bash
$ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/fscreen.apk
```

Install it:

```bash
adb install -r app/build/outputs/apk/release/fscreen.apk
```

A release APK cannot be installed over the debug-signed app - the signatures
differ. Uninstall the debug build first:

```bash
adb uninstall org.fscreen
```

Every later release must use the same keystore so updates install over the
previous version.

If you prefer not to put the password in an env var or properties file, you can
sign the unsigned APK manually (apksigner prompts for the password):

```bash
$ANDROID_HOME/build-tools/36.0.0/apksigner sign \
  --ks ~/.keystores/fscreen-release.jks \
  --out fscreen-signed.apk \
  app/build/outputs/apk/release/fscreen.apk
```

**Never commit the `.jks`/`.keystore` file or `keystore.properties`** - both are
ignored by `.gitignore`.

## Publishing a release from GitHub Actions

`.github/workflows/release.yml` is started manually: on GitHub go to
**Actions → Release → Run workflow**, enter a tag (for example `v0.1.0`) and
optionally mark it a pre-release. The workflow runs the tests, coverage and
license gates, builds the signed release APK and attaches it to a new GitHub
release.

Add these repository secrets first (**Settings → Secrets and variables →
Actions**):

| Secret | Value |
| --- | --- |
| `FSCREEN_KEYSTORE_BASE64` | `base64 -w0 ~/.keystores/fscreen-release.jks` |
| `FSCREEN_KEYSTORE_PASSWORD` | your keystore password |
| `FSCREEN_KEY_ALIAS` | `fscreen` (optional, defaults to `fscreen`) |
| `FSCREEN_KEY_PASSWORD` | optional when it equals the keystore password |

Only the base64 form of the keystore is stored, as a secret - never commit the
keystore itself.

## Installing and using

1. Install the APK on the phone.
2. Run the Kodi FCast receiver add-on on the Kodi box.
3. Open FScreen. The Kodi receiver should appear over mDNS; otherwise tap
   **Add** and enter its IP address.
4. Pick **Entire screen** or **Single app**, pick the audio source, select the
   receiver and tap **Cast**.
5. Accept Android's screen-capture consent dialog.
6. For Quick Settings: edit the tile panel, add **FScreen Cast**, and add one of
   the **FScreen favorite** tiles for each favorite you want one-tap access to.

## Limitations

- Latency is a few seconds: the receiver is playing a live TV-style stream, not
  mirroring. Good for video, slides and demos; not for gaming.
- Apps that set `FLAG_SECURE` (some banking and DRM apps) appear black.
- Single-app capture is chosen in Android's own dialog; the app cannot
  preselect the app for you.
- App audio capture only works for apps that allow playback capture.
- Android allows a limited number of Quick Settings tiles per app; FScreen uses
  one main tile plus four favorite slots.
- The receiver must be reachable on the same LAN as the phone (no guest-network
  client isolation, no VPN-only routes).

## Project layout

```
app/src/main/java/org/fscreen/
  data/        Receiver model, DataStore settings (favorites, recent)
  discovery/   mDNS discovery and /24 network scan for FCast receivers
  fcast/       FCast v3 JSON client, FCast v4 FlatBuffers/TLS client
  cast/        MediaProjection capture, encoders, MPEG-TS muxer, HTTP server,
               foreground service and session orchestration
  tile/        Quick Settings tiles and favorite-slot management
  ui/          Compose UI
app/src/main/flatbuffers/fcast.fbs   FCast v4 schema (namespace adjusted)
```

## License

The app's own source has no license file yet - add one (MIT or Apache-2.0 are
natural choices) before publishing.

Third-party components:

- FCast v4 FlatBuffer schema: MIT, from the FCast project. The generated
  bindings live in `org.fscreen.fcast.v4.flat`.
- AndroidX, Jetpack Compose, Kotlin, kotlinx-coroutines, FlatBuffers Java
  runtime and Material Icons: Apache 2.0.
- The launcher icon is original artwork drawn for this project; the cast and
  heart glyphs are based on Material Design icon paths (Apache 2.0).
