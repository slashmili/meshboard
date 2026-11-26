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

This increment includes web name editing (Help), a connected-participant list,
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

Linear issue/comment and roadmap writes were attempted, but follow-up reads
did not expose those changes. External write-back remains unverified; the
local evidence and pending platform scope above are the reliable handoff.
