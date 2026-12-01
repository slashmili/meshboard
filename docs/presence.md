# Encrypted session presence (MES-4)

Presence extends the existing `meshboard` awareness object, alongside its
ephemeral drawing `preview`:

```json
{"meshboard":{"peerId":"peer-id","name":"Neon guest","cursor":{"x":100,"y":200},"preview":null}}
```

`name` and `cursor` are optional, so existing preview-only peers remain accepted.
Names are trimmed plain text of 1–32 UTF-16 units, with valid Unicode and no
C0/C1 controls. TypeScript and Kotlin use the same ECMAScript whitespace/BOM
boundary rules. A missing name displays a session-local Guest label. Labels and
colors are cosmetic, never verified personal identities. Everyone with an invite
has equal access. Names are held in memory; they are not preferences or accounts.

`cursor` is null or an exact `{x,y}` world-coordinate object, each coordinate
finite and within ±10,000,000. Web mouse/pen hovering sends cursor positions;
touch navigation does not publish a cursor. Updates share the existing preview
coalescing timer, at most one publication per 50 ms during pointer movement.
Leaving the canvas clears the cursor. Tab hiding and window blur clear previews
and cursors. Names remain available while the connection is live.

Each authenticated connection accepts at most 240 awareness messages and 8 MiB
of awareness per second, including relayed updates. The existing 64 client IDs
and 64 KiB JSON per client limits remain. Native budgets are keyed by authenticated
transport peers and removed on disconnect, so full-mesh forwarding does not
consume a single shared session budget. Validation stages all incoming awareness
entries before mutation. Names/cursors only reach the awareness decoder after
the unchanged secure-v1 authentication, decryption and reassembly boundary.

The web displays only awareness belonging to currently admitted peers, and
removes cursors immediately on transport closure. Existing awareness clocks and
30-second expiration also remove stale states. Presence never enters the CRDT
document, undo history, snapshots, recovery state, invite links or signaling.
Cursor colors follow the local canvas appearance; names distinguish participants
even if the color palette hashes collide.

This increment includes web name editing (Participants), a connected-participant list,
live cursors, matching TypeScript/Kotlin fixtures, native awareness send/receive,
and native controller participant state. Native drawing previews publish their
last point as a cursor; rendering/editing participant names and general native
hover/touch cursor/lifecycle integration remain pending. Apple sources are
updated but Apple compilation/runtime, Android checks and physical-device
acceptance have not run on this Linux host. This is not complete MES-4 acceptance.

Local Linux validation used Node 22.23.4, pnpm 9.15.9 and JDK 21:

- `pnpm check`, `pnpm test` and `pnpm build` passed. The full test run passed
  43 shared, 94 web, 15 signaling, 18 Rust and eight Yjs/yrs compatibility tests.
- `./packages/native/gradlew -p packages/native desktopTest --rerun --tests
  meshboard.PresenceTest --tests meshboard.YWireTest` passed seven tests. The
  forced task run ensures that external shared fixture changes are read.
- `pnpm --filter @meshboard/web exec playwright test e2e/presence.spec.ts`
  passed with a temporary equivalent configuration on isolated port 5175. The
  test covers real separate Chromium contexts, names/cursors, pointer exit,
  blur, creator departure, history isolation and absence of the name marker
  from signaling. Its screenshot was visually inspected.
- After `./packages/native/gradlew -p packages/native prepareInterop`,
  `pnpm --filter @meshboard/web exec playwright test -c
  playwright.crdt.config.ts -g 'encrypted presence crosses'` passed against
  real Linux JVM/libwebrtc and Chromium peers, including both directions and
  disconnect cleanup. This targeted direct-connection scenario does not
  establish TURN or physical-device acceptance.
- `git diff --check` passed.

Initial Linear write-back reads were stale. A subsequent read on 2026-12-01
confirmed the earlier issue comments, In Progress state and roadmap entry.

## Participants control — 2026-12-01

The connection-status pill now opens a dedicated Participants dialog beside
Share. It contains the session-name editor and connected peers; the superseded
controls have been removed from Help. On narrow phones the existing pill becomes
a 44 × 44 icon button, retaining its live connection status as an accessible
description. The header stays 61 px high. A 16 px mobile input avoids automatic
form zoom in mobile browsers.

Enter saves a validated name and reports success, Escape discards an unsaved
draft, and closing returns keyboard focus to Participants. Opening the dialog
cancels a canvas gesture and clears the local cursor. Editing still calls the
same ephemeral session-name API; board names, authentication and persistence
are unchanged.

Local checks passed: workspace typechecks, 94 web unit tests, production build,
desktop keyboard/validation/focus browser checks, 320 px touch header/dialog
checks, and the existing encrypted two-browser rename/cursor/cleanup test.
Desktop and phone screenshots were visually inspected and retained under ignored
`build/participants-ui`. The JVM interop test selectors now use Participants;
no new native build, device or live native interoperability result is claimed
for this UI correction. The broader pending native/platform acceptance above
is unchanged.

## PR #35 reconciliation-test hook — 2026-12-01

CI run `46741515893` failed on Linux, both macOS architectures and Android
because the shared reconciliation scenario searched the transpiled session
module for the exact line `const room = provider.room;`. Presence refactoring
removed that unused local. The failure happened before missed-update injection,
not while syncing a board. Other desktop scenarios passed on the inspected jobs.

The scenario now appends a lifecycle wrapper only to its intercepted test module
response. After the real session starts, it validates the provider/update-listener
contract and temporarily detaches the existing application update listener for
one mutation, then restores it in `finally`. It asserts that an actual local
CRDT update occurred. No production global, test fault API, encryption bypass,
source-line marker or skipped assertion was added.

Local Linux validation reproduced the original marker failure. The corrected
real JVM/libwebrtc ↔ Chromium scenario passed for both missed insertion and
deletion. A temporary local mutation disabling native periodic reconciliation
made the same test fail because the native peer never received the missed object.
The exact native source was restored and rebuilt; reconciliation and encrypted
presence then both passed. Workspace typechecks, 94 web tests, production build
and whitespace checks also passed. Cross-platform CI on the pushed head must
provide the Android/Apple results; these local checks do not claim those passes.
