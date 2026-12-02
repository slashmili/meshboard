# Meshboard for iPad

Native Apple mobile releases target iPad only; iPhone users use responsive web.
See the [support matrix](../../../docs/support.md) for native iPadOS 16 versus
Safari 17 web requirements, toolchain constraints and pending boundary checks.

Kotlin/Compose drawing UI hosted by SwiftUI, with native Apple WebRTC and URLSession
signaling. iOS can create or join the same CRDT session as web, macOS, and Android.
Use **Share → Create invite**, **Join → Scan QR code**, or paste a full invite. Each peer connects
directly to every other peer; there is no privileged host. Invites include a QR code.

Pen, shapes, whole-object eraser, colors/widths, and two-finger pan/zoom are available.
Drawing stays in memory through rotation and is lost when the app process ends or
when you leave. Pressure data is implemented; actual Apple Pencil feel and palm
behavior need physical-device checks. Portable snapshots have shared file-picker UI through **Board options → Snapshots**;
Apple compilation/runtime and actual save/import still require platform validation.
The Saved boards UI and protected local recovery adapter are implemented, but
Apple compilation and device acceptance for this increment remain pending. Recovery
is explicitly opt-in; opening the app does not silently resume stored data.
See [local recovery](../../../docs/local-recovery.md).
The app uses yrs and the y-webrtc sync profile, with invite-secret authentication
and AES-256-GCM application encryption through CryptoKit; see the
[security checklist](https://linear.app/slashmili/document/encrypted-sessions-security-design-and-validation-f70efdce32e6). Run
`bash scripts/test-apple-crypto.sh` from the repo root on macOS before simulator tests.

## Fresh Mac setup

Install and open full Xcode, finish first-launch setup, and install an iOS runtime
with an iPad simulator. Command Line Tools alone cannot build iOS. Select the full
Xcode installation for command-line tools. See [Apple's component setup](https://developer.apple.com/documentation/xcode/downloading-and-installing-additional-xcode-components).

Check the selected toolchain before changing dependencies:

```sh
uname -m
sw_vers
xcode-select --print-path
xcodebuild -version
xcrun simctl list devices available
mise exec java@temurin-21 -- java -version
```

The project pins Kotlin 2.2.21, Compose 1.9.3, Gradle wrapper 8.14.5, and Android
Gradle plugin 8.9.3. Check [Kotlin's compatibility table](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)
when changing Xcode or dependencies; explain required compatibility changes before
upgrading the shared stack. Keep local signing settings and credentials out of Git.

## Build and run

Requires an Apple Silicon Mac, full Xcode, JDK 21, and an installed iPad simulator.
Use the root mise configuration. Allow 10–15 GB of free space for native caches.
Deployment target is iOS/iPadOS 16; older supported OS versions still need device
validation. The simulator/device builds have been checked with Xcode 26.6 and the
existing Kotlin 2.2.21 / Compose 1.9.3 pins. Kotlin's documented Xcode version is 26.0;
these local checks do not establish general compatibility with all newer SDKs.

```sh
mise exec node@22 pnpm@9 -- pnpm ios
```

The script selects a booted iPad, otherwise an iPad on the newest installed runtime.
Set `MESHBOARD_IOS_SIMULATOR` to a simulator UUID to select a specific device.
`pnpm build:ios` builds without launching. `pnpm build:ios:device` checks an unsigned
ARM64 device app, which cannot be installed directly without signing.

### Local signing team and app address

Per-developer settings live in `Config/Local.xcconfig`, which Git ignores. Copy
`Config/Local.xcconfig.example` and set:

- `DEVELOPMENT_TEAM`: your Apple team, for signed device builds. Change the team
  here; choosing one in Xcode's Signing tab writes it into the project file.
- `MESHBOARD_APP_ORIGIN`: the default **App address** for new invites, as an HTTPS
  origin. xcconfig treats `//` as a comment, so write `https:/$()/board.example.com`.

Without the file, simulators default to `http://127.0.0.1:5173` and devices to a
blank `https://` address.

Apple targets are enabled by `-Pmeshboard.ios=true`; desktop/Android builds remain
independent of Xcode. Xcode's build phase invokes `embedAndSignAppleFrameworkForXcode`
and finds mise even when opened from Finder. No CocoaPods or XcodeGen is required.
SwiftPM pins `stasel/WebRTC` at **153.0.0**, including its binary checksum and resolved
revision. The XCFramework contains device and simulator slices. The app embeds it
and uses `@executable_path/Frameworks` at runtime. WebRTC creates only data channels and does not request camera/microphone access
or create media tracks. The separate, optional QR scanner requests video-camera
access only after choosing **Join → Scan QR code**.

### Build and launch troubleshooting

- Native compilation previously exhausted disk space; check available space before
  retrying a failed compiler/cache task.
- The Xcode host explicitly targets ARM64. Requesting an Intel simulator slice
  without a matching Kotlin target caused Compose resource synchronization to fail.
- Keep `CADisableMinimumFrameDurationOnPhone` enabled in `Info.plist`; Compose's
  startup check aborted the app when that entry was missing.
- Keep `@executable_path/Frameworks` in the runtime search path for embedded WebRTC.

## CRDT toolchain and validation

Every simulator/device and Debug/Release build links yrs. Install stable Rust:

```sh
rustup target add aarch64-apple-ios aarch64-apple-ios-sim
pnpm test:ios # full Kotlin simulator suite, including controller tests
pnpm test:crdt:ios # standalone Rust binding and Yjs/yrs compatibility checks
pnpm test:interop:ios # keep pnpm turn running
pnpm build:ios:device
```

Normal `pnpm ios` creates/joins `#crdt=` invites and uses port 5173 for local
simulator sharing. No preview environment variable is needed. Device builds use
a reachable HTTPS/WSS origin and TURN service. The test listener remains restricted
to Debug simulator builds; it is not included on devices or in Release.

## Camera and store privacy

The scanner uses AVFoundation QR metadata on the iPad. Frames stay in memory on
the device; they are not saved, uploaded, shared over WebRTC or analyzed remotely.
The invitation secret stays local and enters the existing encrypted join path.
Arbitrary scanned URLs are never opened. The join dialog warns that a valid scan
immediately replaces the local board; an invalid code leaves it intact.

`NSCameraUsageDescription` explains the scanning purpose. Camera access is
optional: denial/restriction offers Settings and cancellation back to paste.
The camera pauses while inactive and stops on cancellation/result/disposal.
Preview orientation follows the current iPad window. No microphone or photo
library permission is added.

App Store preparation (MES-18) must describe optional on-device QR scanning and
review the final release's App Privacy answers; the scanner adds no camera-image
collection. Apple compilation/simulator checks require macOS/Xcode. Physical
iPad acceptance must separately cover Pencil/touch interaction, first-use and
denied/restricted permissions, Settings recovery, portrait/landscape/resizing,
background/foreground, repeated detections, web/native-displayed QR codes,
invalid invites and wrong-key rejection. Simulator/synthetic checks cannot
establish camera acceptance.
