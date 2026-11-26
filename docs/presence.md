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

Local validation includes web/shared tests, focused Kotlin awareness tests,
production build, a separate-browser encrypted presence flow, and a real
Linux JVM/libwebrtc ↔ Chromium presence flow. Full commands and results are
recorded on MES-4 in Linear.
