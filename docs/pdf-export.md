# PDF export

The web app's **Export PDF** control is in the canvas footer. It captures the
committed board when **Save PDF** is pressed. It excludes unfinished strokes,
remote previews, cursors, selection handles, the viewport/grid and application
UI. Export does not change the document or enable local recovery. All rendering
and file creation happen locally; no board or invitation is uploaded.

## Page and rendering policy

- A4 landscape, 841.89 × 595.28 points, with 24-point white margins.
- Canonical light ink colors on white paper, independent of the app theme.
- Fixed scale: one board coordinate unit is 0.75 PDF points (96 CSS pixels per
  inch). Text is never shrunk to fit the whole board.
- Bounds include stroke caps, pressure widths and resolved connector geometry.
  Pagination starts at the top-left content bound, proceeds left to right, then
  top to bottom. Objects crossing a tile boundary continue on the next page.
  Empty space between distant objects is retained. An empty board exports one
  blank page.
- The existing SVG element renderer produces each tile at 216 dpi. This retains
  Unicode, pressure, embedded PNG/JPEG images and each supported element type.
  The tile is embedded as a high-quality JPEG in the PDF. Text remains visually
  readable, but is not selectable/searchable or tagged for assistive readers.
  This is a visual export, not an editable/vector interchange format.
- Maximum 32 pages and 32 MiB output. One canvas of approximately four million
  pixels is reused sequentially; no board-sized bitmap is allocated. Large
  extents fail with a clear error before rendering. Image bytes and final PDF
  size are bounded. Cancel is checked before decoding, between pages and before
  writing. Embedded image data is schema-validated and decoded; external image
  URLs are rejected.

Browsers supporting the File System Access API offer a save picker immediately
from the user's click. Cancellation is quiet, and a failed or cancelled write
aborts the pending writable file. Other browsers use a local PDF download.
Cancelling the export dialog or a save picker leaves the active board intact.
The fallback download's eventual destination/cancellation is controlled by the
browser. Neither path includes room IDs, invitation secrets, authentication
challenges, cipher state, awareness or CRDT history in the PDF.

## Current coverage and remaining work

This increment implements the web flow. Chromium tests exercise real download,
cancel, write failure, all element types, Unicode/pressure/image/connector
rendering and multiple pages through the production UI. Focused unit tests check
pre-start/font-wait cancellation and external-image rejection. Representative two-page
output is rendered with Poppler and visually reviewed. Unit tests cover content
bounds, row-major page layout, connector resolution and portable filenames.
TypeScript and production-bundle checks also run. Browser tests use public
interactions and exported downloads, so they run against both development and
the production preview used in CI; they do not import development-only source URLs.

Native desktop, Android and iPad PDF rendering/save/share are pending. Firefox,
WebKit/Safari, physical devices, CI and platform save dialogs remain separate
acceptance checks. Filenames use the shared board-name metadata when present,
including after resuming a remembered board. Unnamed boards use `Untitled-board.pdf`.
The issue remains In Progress, with actual results recorded in Linear.

The browser implementation uses pinned [pdf-lib](https://pdf-lib.js.org/docs/api/classes/pdfdocument)
for PDF image embedding and serialization.
