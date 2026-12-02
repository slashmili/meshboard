# PDF export

The web app's **Export PDF** control is in the canvas footer. Native desktop has
**Export PDF** in the bottom action bar; tablets expose it in the board menu. It captures the
committed board when **Save PDF** is pressed. It excludes unfinished strokes,
remote previews, cursors, selection handles, the viewport/grid and application
UI. Export does not change the document or enable local recovery. All rendering
and file creation happen locally; no board or invitation is uploaded.

## Page and rendering policy

- A4 landscape, 841.89 × 595.28 points, with 24-point margins.
- The exporting participant's effective appearance is captured when **Save PDF**
  is pressed. Light uses the light canvas paper and canonical ink; Dark uses the
  dark canvas paper and display-mapped ink. System resolves locally. Margins use
  the same paper color as the canvas. Sticky notes retain their light paper and
  canonical text, and embedded images keep their pixels. Export never changes
  shared colors or follows another participant's preference.
- Fixed scale: one board coordinate unit is 0.75 PDF points (96 CSS pixels per
  inch). Text is never shrunk to fit the whole board.
- Bounds include stroke caps, pressure widths and resolved connector geometry.
  Pagination starts at the top-left content bound, proceeds left to right, then
  top to bottom. Objects crossing a tile boundary continue on the next page.
  Empty space between distant objects is retained. An empty board exports one
  blank page.
- Web uses the existing SVG element renderer; native uses the shared Compose
  canvas element renderer. Both produce each tile at 216 dpi. This retains
  Unicode, pressure, embedded PNG/JPEG images and each supported element type.
  Each tile is embedded as a high-quality JPEG in the PDF. Text remains visually
  readable, but is not selectable/searchable or tagged for assistive readers.
  This is a visual export, not an editable/vector interchange format.
- Maximum 32 pages and 32 MiB output. One canvas of approximately four million
  pixels is reused sequentially; no board-sized bitmap is allocated. Large
  extents fail with a clear error before rendering. Image bytes and final PDF
  size are bounded. Cancel is checked before decoding, between pages and before
  writing. Embedded image data is schema-validated and decoded; external image
  URLs are rejected.

Native apps use the existing FileKit system save/export flow (Android document
provider, desktop file dialog, iOS document export). Cancellation is quiet; read,
render and write failures remain visible in the export dialog for retry. The
Android activity initializes FileKit before any save or picker operation.

Browsers supporting the File System Access API offer a save picker immediately
from the user's click. Cancellation is quiet, and a failed or cancelled write
aborts the pending writable file. Other browsers use a local PDF download.
Cancelling the export dialog or a save picker leaves the active board intact.
The fallback download's eventual destination/cancellation is controlled by the
browser. Neither path includes room IDs, invitation secrets, authentication
challenges, cipher state, awareness or CRDT history in the PDF.

## Current coverage and remaining work

Local Linux/JVM validation covers the bounded PDF container and cross-reference
object offsets, tile layout and connector resolution, two-page native Light/Dark
output with every element type, Unicode/emoji/pressure/images, and export-dialog
cancellation/write failure. Poppler renders of both pages in each native theme
were visually inspected. Native output reuses the on-screen element renderer;
transient layers are never passed to it.

Production Chromium checks cover existing filename/download/error/cancellation
behavior and all-element pagination, plus explicit Light/Dark, System light/dark
and two real encrypted collaborators exporting different appearances. Embedded
JPEG paper and ink samples verify theme colors while the shared drawing remains
unchanged. Representative files are also rendered with Poppler for visual review.

Android instrumentation exercises the real document save flow through a test-only
provider, validates the saved PDF with Android's PDF renderer, and checks cancelled
save/retry without losing the drawing. This is emulator evidence, not physical
stylus or document-provider acceptance. Actual command/results and any failed or
pending checks are recorded on MES-3.

Apple compilation/runtime and native iOS file export, packaged macOS/Windows,
Firefox/WebKit/Safari, physical devices and hosted CI remain separate acceptance
checks. Filenames use shared board-name metadata, including after recovery.
The issue stays In Progress until the remaining platform checks are complete.

Web uses pinned [pdf-lib](https://pdf-lib.js.org/docs/api/classes/pdfdocument) for
PDF serialization. Native uses a small bounded PDF 1.4 JPEG container and existing
platform image encoders; no extra PDF library or network service is introduced.
