# Local board recovery

Recovery is off by default. **Saved boards → Remember this board on this device**
creates an invite if needed and explicitly retains that invite's secret and the
full CRDT checkpoint/history on this device. Names come from the saved CRDT state.
The consent text explains that anyone able to access the browser profile or app's
local files can resume the board. These are local files, not encrypted exports or
cloud storage. No signaling/server persistence is introduced.

Opening the app, an invite or the saved-board list never silently resumes a copy.
**Resume** validates a fresh document before replacing the active board, then
joins the original invite through a new transport with fresh challenges/counters.
Authentication, cipher state, certificates, previews and participant names are not
stored. The ordinary secure-v1 admission path remains required. Checkpoint state
preserves tombstones and merges with peer changes on reconnect. Portable import
is separate and starts a new room/key; it must stop the previous board's recovery
before replacing the document.

**Delete saved copy** deletes only the device-local checkpoint. It stops this
board's autosave without clearing the active drawing or affecting participants.
An already queued autosave cannot recreate a deleted record; explicit remembering
again is required. Failed writes retain the previous complete checkpoint and
active board. Corrupt records are listed for deletion, and failed resume keeps
the active document. Native resume also decodes embedded images before replacing
it; web resume validates the latest record under the transaction lock and decodes
images before replacing the document.

## Storage

Web uses bounded version-1 records in localStorage. Web Locks serialize each
room's read/merge/write, resume and deletion across tabs; no unsafe unlocked
fallback is used. Web Locks are available below the declared browser floors
([Safari 15.4](https://webkit.org/blog/12445/new-webkit-features-in-safari-15-4/),
[Firefox 96](https://www.firefox.com/en-US/firefox/96.0/releasenotes/)).
When locks/storage are unavailable, the UI explains that recovery is unavailable
and drawing continues in memory. An interrupted or closing tab retains the last
complete checkpoint; asynchronous work queued at unload may not complete.

Native version-1 records contain only `version`, `invite`, `state` (base64 full
CRDT state) and `savedAt`. They are bounded to 3 MiB records / 2 MiB state. Native
storage is device-local and independent of the web record envelope:

- Linux: `$XDG_DATA_HOME/Meshboard/recovery`, defaulting to
  `~/.local/share/Meshboard/recovery`.
- macOS: `~/Library/Application Support/Meshboard/recovery`.
- Windows: `%LOCALAPPDATA%/Meshboard/recovery`.
- Android: the app's private `noBackupFilesDir/recovery`.
- iOS: the app's protected `Library/Application Support/Meshboard/recovery`,
  excluded from backup; access uses the controller's main-thread execution.

Desktop/Android merge the latest checkpoint while holding per-room in-process
and OS file locks, write a private temporary file, force its contents, and use an
atomic replacement. There is no non-atomic fallback. POSIX directories/files use
owner-only access. iOS writes atomically with file protection and excludes its
recovery directory from backup. A storage failure leaves recovery visibly in an
error state. No recovery files are created until explicit opt-in.

The controller's CRDT mutation revision avoids serializing unchanged board state
on connection/presence reports. UI state and awareness never enter checkpoints.

## Validation

Local Linux/JVM checks cover explicit/default-off behavior, full-history restart,
rename display, corrupt/write-failure handling, concurrent window merge/deletion,
actual controller replacement, and narrow tablet/desktop controls. Browser tests
exercise genuine Web Locks across tabs, queued deletion/autosave races, latest
checkpoint resume and unavailable-lock behavior. A live JVM/libwebrtc/browser
scenario restarts the native process, merges edits/deletion made while absent,
and continues drawing after deleting the saved copy.

The Android landscape Pixel Tablet API-35 regression covers disk-backed recovery
through a new controller, explicit resume and deletion preserving drawing. This is
not a physical-device/process-kill guarantee. Apple compilation, iOS simulator/
physical-device checks, macOS/Windows packaged runtime and minimum-OS behavior
remain pending. CI must validate the user-signed/published changes separately.
