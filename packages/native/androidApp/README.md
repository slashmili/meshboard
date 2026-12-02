# Android sharing — checkpoint 4b

This Android app uses the shared Kotlin Multiplatform drawing model and a Compose
touch interface. It supports pen, rectangle/ellipse/line, whole-object eraser,
six colors, three widths, and pan/zoom. Minimum Android version: 8.0 (API 26).
The default test device is an Android 15 (API 35) x86_64 Pixel Tablet in landscape.
Native releases target tablets only; Android phones use responsive web.
See the [support matrix](../../../docs/support.md): API 26 is a declared build
floor, while current CI uses API 35. Minimum-version and physical ARM64 acceptance
remain pending; emulator results do not establish those checks.

Android can create an invite link/QR or join a web/desktop invite. Native
`org.webrtc` data channels carry drawings, live previews, erasing, and snapshots;
OkHttp carries only connection metadata to signaling. TURN fallback is wired in.
Internet/network-state permissions support sharing. Camera access is requested only after choosing **Join → Scan QR code**; microphone and storage permissions are not requested.
The ViewModel keeps drawings through screen recreation/rotation. Recovery is off by default: finishing the activity or process death discards the
active in-memory board. **Board options → Saved boards** explicitly opts into
app-private no-backup checkpoints and provides resume/delete. Opening the app
never silently resumes a saved board. See [local recovery](../../../docs/local-recovery.md).

## Run

Use JDK 21 and install Android SDK platform 35, build-tools 35.0.0, platform-tools,
the emulator, and a compatible system image. Set `ANDROID_HOME` to your SDK folder;
the scripts also recognize an ignored `.android-sdk` folder in the repository root.
Accept the Android SDK licenses through the SDK manager before building.

Start the project-local tablet from the repository root:

```sh
pnpm emulator:android
```

This creates `meshboard-tablet-api35` from the Pixel Tablet hardware profile on
first use and reuses it afterward. It uses the installed
`system-images;android-35;default;x86_64` image, software graphics, and emulator
port 5554. No extra image download is needed if the phone setup is already installed.
The display is 2560 × 1600 at 320 dpi (1280 × 800 dp), so Android uses its
tablet configuration rather than a magnified phone screen.
The helper refuses to replace another running emulator; close the phone emulator
first. Its in-memory board is lost unless another participant still holds a copy.
Keep this terminal open. You can also use Android Studio's Device Manager.

Once the tablet has booted, in another terminal:

```sh
pnpm android       # Build, install, and open Meshboard on emulator-5554
pnpm build:android # Build only
pnpm test:android  # Instrumented drawing, pinch, clear, recreation, and invite UI tests
pnpm test:interop:android # Real Android/web/desktop sessions; run pnpm turn first
```

All Android commands use one script, `scripts/android.mjs`, with modes for
`emulator`, `run`, `build`, `test`, `interop`, and `crdt-test`. Start the emulator once, then
use the app commands repeatedly; rebuilding does not restart Android. The app
commands also work with a tablet started from Android Studio or a connected physical tablet.

Set `ANDROID_SERIAL` for a different device. Keep only the intended device online
when using these scripts. The APK is
`packages/native/androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

Android is enabled with `-Pmeshboard.android=true`; ordinary `pnpm native` and
`pnpm test:native` do not require an Android SDK. The app module depends on the KMP
library; JVM WebRTC and desktop-specific UI stay in `desktopMain`.

## Try it

Draw with one finger or the emulator mouse. Choose shapes and colors, change the
stroke width, then erase by touching an object's outline. Clear asks for confirmation.
The compact header keeps Join/Share visible; **⋮ → Clear board / Help** holds
the less frequent actions. Connection status sits underneath the small wordmark.
Two fingers pan and pinch; adding a second finger cancels the unfinished stroke,
and drawing resumes only after all fingers lift. Use the emulator's Ctrl/Cmd pinch
gesture, or use the zoom buttons and Pan tool. Reset view restores the origin.
Rotate the emulator to check that your objects stay on the board.

For sharing, keep `pnpm dev` and `pnpm turn` running on the host computer:

1. In Android, choose **Share → Create invite** using the default app address.
2. Copy the invite and open it in your computer's browser (or paste into desktop's
   **Join** dialog). Wait for **1 peer connected**, then draw/erase on both sides.
3. Try the reverse: create on web/desktop, copy its full invite, then paste it
   into Android's **Join** dialog. Joining replaces the current Android canvas.
4. Add a third participant and let the creator leave. The others keep drawing.
   Rejoin using the same invite while another participant is still connected.

The **debug emulator build** maps localhost/127.0.0.1 network destinations to
Android's host alias `10.0.2.2`. Local-development TURN destinations receive the
same translation; invite links retain the host's original address. You do not
need to expose the development services to your LAN or configure `adb reverse`.
Cleartext traffic is allowed only for these three local hosts in debug builds.
Release builds require HTTPS/WSS. Physical devices require a reachable HTTPS
app origin and TURN service; loopback invites/QR codes will not work on a phone.
Choose **Join → Scan QR code** to scan a Meshboard invite in the app, or paste the full link. A valid scan immediately joins the board after the join dialog warns that the local copy will be replaced. Invalid codes keep the current board and return to the paste/scan flow. Native deep links remain separate work.

The ViewModel also retains the connection across activity recreation. Background
suspension/process death is not a persistent session or background-service guarantee.
Leaving discards the local board. As elsewhere, there is no host after creation.
Normal sessions authenticate DTLS fingerprints using the invitation secret and
encrypt board/awareness traffic with AES-256-GCM. There is no plaintext fallback.
Device acceptance remains distinct from this implemented protocol; see the
[security validation record](https://linear.app/slashmili/document/encrypted-sessions-security-design-and-validation-f70efdce32e6).

Interop tests install a separate test APK and control the real Android controller
through a loopback socket temporarily forwarded by adb. This adapter is not in
the app APK. Tests verify both platforms creating, previews/drawing/erasing,
12,000-point late-join snapshots, Android/web/desktop full mesh, creator departure,
rejoining, and relay-only traffic through actual Coturn. `test:android` skips this
opt-in harness and runs the UI tests without requiring a server. Interop tests
need Playwright Chromium, just like `test:interop`; a compatible installed browser
can be selected with `PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH`.

Pressure data and undo/redo are implemented; physical stylus acceptance remains
pending. Saving/recovery and export remain separate pending features.

## Rust toolchain

Every debug and release APK includes yrs for ARM64 and x86_64. Install stable
Rust and NDK 28.2 into the SDK used above:

```sh
rustup target add x86_64-linux-android aarch64-linux-android
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" 'ndk;28.2.13676358'
pnpm test:crdt:android
```

32-bit Android devices are not supported. `pnpm test:crdt:android` runs JNI tests
and cross-language compatibility through the emulator. `pnpm test:interop:android`
runs normal-app UI and Android/web/desktop tests, including reconnect recovery.
No preview flag is needed. Physical devices require reachable HTTPS/WSS/TURN;
manual ARM64 and restrictive-network checks remain in the validation checklist.

## Camera and store privacy

The optional scanner uses ZXing locally. Camera frames are decoded in memory,
never saved, uploaded, sent over WebRTC, or included in analytics. The decoded
invitation stays local; only the existing authenticated encrypted session flow
uses it. It never opens arbitrary scanned URLs. Camera permission is optional
for installation and joining by pasted link. Denial offers app Settings and
paste fallback; camera errors offer retry/cancel. Leaving the scanner releases
the camera; backgrounding pauses it. Activity recreation cancels the scanner
and retains the ViewModel's board.

Google Play preparation (MES-19) must describe this on-device scanning purpose
and the optional CAMERA permission. This feature adds no camera-image collection
or photo-library access. Final Data safety answers must cover the whole release,
not just this scanner. Physical tablet checks must cover first-use permission,
denial/restriction, Settings recovery, rotation/backgrounding, QR codes displayed
by web/native, malformed invites and wrong-key rejection. Emulator and synthetic
QR tests do not establish physical-camera acceptance.
