# Portable board snapshots (version 1)

The `.meshboard` file format is UTF-8 JSON, at most 2 MiB (2,097,152 bytes).
Before either platform's JSON parser runs, a quote/escape-aware scan rejects
container nesting deeper than 16 (the root object is depth 1). Current elements
need at most five levels; brackets and quotes inside strings do not count.
The complete object contains exactly these fields:

```json
{"format":"meshboard","version":1,"name":"Neon Kernel Riot","elements":[]}
```

`name` is trimmed, nonempty plain text, at most 60 UTF-16 code units, with valid
Unicode and no C0/C1 controls. Trimming uses the shared board-metadata contract:
the frozen Unicode White_Space set plus BOM, on both platforms. Export/import
rejects names with this whitespace at either edge rather than changing the name.
`elements` contains the existing
atomic [shared element format](../packages/shared-protocol/README.md), at most
2,000 elements with unique IDs, at most 12,000 points per element and eight
embedded images. Image, text, coordinate, width, pressure and attachment limits
are unchanged. A connector may refer to a deleted target, as in a live board.
Elements retain their array order; pressure and connector IDs are preserved.
An empty board is valid. Unknown fields, formats and versions are rejected;
there are no migration layers for unreleased formats.

The file includes visible content and the board name only. It excludes room IDs,
invitation secrets, cipher keys/counters, authentication challenges, awareness,
previews, undo history, deleted objects and CRDT operation history. Files are
portable plaintext chosen explicitly by the participant; protect them accordingly.
Export does not enable automatic local recovery.

Import must bound the byte read, validate the entire file, decode embedded images
and preflight its contents in a fresh CRDT document before replacing a live board.
Schema validation alone does not establish that the resulting CRDT encoding fits
its separate 2 MiB limit. A failed or cancelled operation preserves the current
board. A successful import starts a new room with a fresh invitation secret;
it never joins the exported session. Opt-in recovery uses a separate envelope
containing the original CRDT state and invitation, preserving reconnect semantics.

## Application actions

On web, open **Board options** and choose **Export snapshot** or **Import snapshot**.
On desktop, use **Snapshots** beside Image/Undo/Redo; on tablets, use
**Board options → Snapshots**. Native actions use the platform document picker.
Export uses the board name as a safe `.meshboard` filename.

Import reads at most 2 MiB plus one overflow byte, validates the portable envelope
and fully decodes embedded images. Confirmation explicitly replaces this local
copy. A separate CRDT document enforces the binary/visible-state limits before
any live document is replaced; the imported document starts with no undo history.
Native initialization uses one atomic shared-Rust operation, avoiding repeated
whole-document copies for each imported object.
The app generates a new room and invitation secret, then starts the imported
session. Other participants on the previous board can keep drawing. Saved copies
are retained, and the previous board's recovery opt-in does not transfer.
Cancellation, invalid origins, malformed files, oversized content and failed
image decoding retain the active document.

The shared native implementation supplies desktop, Android and iPad flows.
Apple compilation/runtime, native system-picker saves and packaged macOS/Windows
execution still require their platform checks; Linux/JVM or Android build success
does not certify those platforms.

## Local validation — 2026-11-26

The codec hardening increment passed with pinned Node 22.23.4/pnpm 9.15.9:
all 70 shared-protocol tests, workspace `check` and production `build`.
Pinned JDK 21 Gradle focused `BoardSnapshotTest` and `BoardMetadataTest` passed
seven tests on Linux/JVM. Shared fixtures exercise BOM/FEFF, NEL, NBSP and
unmatched UTF-16 surrogates; both codecs reject near-2-MiB hostile nesting before
parsing, preserve previously decoded content, and ignore escaped punctuation in
text strings when counting nesting. Native export validates UTF-16 before UTF-8
encoding can replace invalid surrogate code units.

These checks do not establish application import/export, runtime file interchange,
encrypted imported-board joining, CI, other operating systems or physical-device
acceptance. The initial codec increment also passed 90 web and 15 signaling
tests locally; those suites were not rerun for this narrow hardening increment.

## Application validation — 2026-12-02

Local Linux checks passed with pinned Node 22.23.4/pnpm 9.15.9/JDK 21:
workspace check/test/build (113 web, 73 shared, 15 signaling, 21 Rust and nine
Yjs/yrs compatibility cases); Rust formatting, all-target/all-feature clippy with
warnings denied and library documentation; ten production browser snapshot/name/
recovery scenarios; real JVM/libwebrtc–Chromium snapshot interchange and an
encrypted imported-session rename; and the full desktop suite (126 passed,
one existing opt-in host-appearance test skipped).

The native 2,000-object case took 0.19–0.36 seconds in local debug runs after
atomic bulk initialization. Native tests cover invalid/duplicate/oversized
bridge inputs, failure atomicity, history isolation and cancellation before the
controller commit. Wide tablet menu scroll, inside-gap input blocking, outside
scrim dismissal and desktop actions at 1024/1280 pixels also passed.

Android debug compilation passed for both native ABIs. The final landscape Pixel
Tablet Android 15 run passed three instrumentation cases: bulk initialization,
raw JNI rejection/atomicity, and FileKit activity-result cancellation (a stubbed
RESULT_CANCELED response). This verifies the rebuilt Android Rust library; it does
not establish a physical document-provider save/import. Apple compilation/bridge/simulator/device/Release checks, packaged
macOS/Windows runtime, physical devices, hosted CI and combined recovery/presence/
PDF integration remain pending. The issue's latest Linear entry records newer
platform results and the exact local handoff.
