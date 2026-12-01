# Cabessa Social 0.1.9: onboarding, local choices and diagnostics

This is a source milestone. The latest signed installation remains 0.1.6.
The owner-only 0.2.0 beta is a separate step, with live-account and device
acceptance. No release signing material is needed for this milestone.

## What changes

### A short first-use guide and an independent identity

Three Hebrew/English pages explain Stories and messages, the chronological
Following feed, one explicitly selected Reel, and the independent Feed, Story
and Both hide choices. The guide uses the existing native-style controls,
light/dark palettes, RTL layout and scrolling page scaffold. It can be reopened
from Settings. Later and Complete are separate durable decisions; dismissing a
completed guide early does not undo completion.

The automatic offer requires the actual attached, focused native tab bar and
current native session. It appears at most once per process and records no
account or media information. The current guide closes when its host pauses,
is destroyed or changes session. Failed preference commits restore the prior
decision, or require a restart when that restoration is uncertain.

Cabessa now has its own blue C launcher mark, including adaptive and monochrome
variants. The application and launcher aliases use the same mark. The patch
adds new resource names rather than replacing Instagram image resources.

### Reviewed content backups

Settings offers **Content backup / גיבוי בחירות התוכן**. Export first shows the
current account's hidden Feed and Story choices. The user then chooses a local
document destination. The JSON includes the owner's numeric account ID and
the saved IDs and handles of hidden accounts. It is unencrypted, and the UI
discloses those contents before saving.

The backup intentionally covers the two content-choice maps. It contains no
login credentials, sessions, tokens, media, messages, manually viewed history,
display preference or writable product-policy flag. The hard navigation and
content restrictions do not come from importable preferences.

Import validates the complete document before presenting an actionable review:

- Fixed format `cabessa-content-preferences`, schema version 1.
- At most 2 MiB and 10,000 entries per channel.
- Strict UTF-8, canonical IDs/handles and exact value types.
- No unknown or duplicate fields, duplicate channel IDs, nested arbitrary data,
  unsupported versions or trailing content.
- The file owner must match the current native account. The original session
  object must still be the same, even after signing into the same numeric owner.

The review lists added, removed and renamed entries. Its paginated union includes
accounts that become visible again, not just accounts in the incoming file.
Stable IDs and differing saved channel labels are visible. Labels come from
the current choices or the file; importing does not query Instagram to verify
the latest handle.

**Apply import** replaces both maps in one transaction. The store compares the
reviewed baseline under the same lock as ordinary edits. A newer local change
blocks the old review. A failed commit rolls back both maps; an unconfirmed
rollback quarantines that owner while retaining the existing conservative
filtering behavior. Other account keys are untouched. Reading a file, cancelling
the picker or merely opening the review does not modify choices.

### Voluntary local diagnostics

**Local diagnostics / אבחון מקומי** creates a report only when requested. The
page shows both a translated explanation and the complete JSON before saving.
Fields are a strict allowlist: release, Android API, normalized language/theme,
coarse account-context availability, local storage states and bounded counts.
Unknown storage uses `null`, not a misleading zero. Quarantine is visible.

The report contains no account IDs or handles, viewed-post IDs, content, URLs,
credentials, device fingerprint, timestamps, raw exceptions or logcat output.
It explicitly states that network/server checks were not run. There is no
uploader, recipient, automatic sharing or background diagnostic logger.

## File and window ownership

`LocalDataActivity` is an opaque non-exported Activity in the caller's process
and task. Its one-use launch ticket refers to an in-memory native session; no
account object, backup bytes or URI is serialized in an Intent or saved state.
Process restoration or Activity recreation closes the unrecoverable operation.

Picker results wait for actual resume and window focus before being consumed.
Import requires another explicit confirmation after reading. Every page action
belongs to its attached, focused originating page; a retained old Apply or
Cancel button cannot operate on a newer preview or job. Normal return silently
revokes the handoff before the origin resumes.

Document reads and writes use `content://` and Android's document picker, with
local-only/openable options and no persistent URI grants. Provider I/O, close
and potentially blocking cancellation run away from the main thread. There is
one global I/O slot, no queue, a 30-second timeout and a 2 MiB read limit. The
slot remains occupied until a cancelled provider actually returns, preventing
unbounded workers. A provider that ignores cancellation can keep this feature
busy until it returns or the app restarts.

A failed or interrupted save can leave an empty or partial file at the chosen
destination. The UI reports that outcome and does not claim a valid backup or
delete an arbitrary provider document. This warning survives a background
interruption as a coarse boolean, without retaining the URI.

Android API references: [document access](https://developer.android.com/training/data-storage/shared/documents-files),
[ContentResolver](https://developer.android.com/reference/android/content/ContentResolver),
[CancellationSignal](https://developer.android.com/reference/android/os/CancellationSignal).

## Verification and critical review

The [local-data review](LOCAL_DATA_REVIEW_019.md) distinguishes helper authorship
from independent review of Activity/session integration. The
[publication record](../release/0.1.9-PUBLICATION.md) records final source
[`7c74d38`](https://github.com/dvicabi/Projects/commit/7c74d38a6e1c6690900a67986353e3595ca41163), hashes, CI links, failures and captures.

All 159 source tests and 55 release/integration tests passed locally and in CI.
All 22 patches passed FULL/validate integration on the verified original input,
with five same-output DEX checks and compiled application/16-alias branding.
Production compilation covered 74 Java and 27 Kotlin files.

Android CI passed 23 framework cases and 146 UI renders across normal and
320dp/130% text modes. Its 149 named captures include three player images.
All 74 new captures and selected existing Hebrew screens were visually reviewed.
Real resource-encoding and Activity startup failures were corrected, followed
by a visually discovered Hebrew handle-direction defect. Display-only LTR
isolates keep `@old → @new` together without changing backup data. An Android
negative control reproduces the defect and checks its correction. A separate
layout assertion confirms the final guide note is fully reachable by scrolling
while both footer actions remain visible.

The Android harness exercises production Activities, document descriptors and
the result/lifecycle path with a private synthetic picker/provider and account
bridge. It does not establish compatibility with every vendor picker, a
cross-UID provider grant, live Instagram authentication or native server actions.
The full modified Instagram output remains unsigned and is checked statically.

## Next steps

1. Prepare the owner-only 0.2.0 beta from the exact verified source and original
   base, preserving the existing package and owner signing identity.
2. Complete owner-device login/2FA, account switching, actual Story handoff,
   share/report Back paths, Following pagination, upload, notifications,
   document providers, traffic and update-over-existing-install acceptance.
3. Keep the remaining social features explicit: full safe profile navigation,
   child-to-child reply semantics, comment attachments, editing and deletion
   still require native-contract work. No placeholder control is presented as
   a completed action.
