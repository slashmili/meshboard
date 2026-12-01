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

Current increment provides matching TypeScript/Kotlin codecs, shared fixtures
and validation tests. Application file pickers, fresh-session controller wiring,
image decode preflight and live encrypted import acceptance are pending.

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
