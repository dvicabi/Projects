# Local data tools: 0.1.9 critical review

Reviewed on 2026-12-01 against the working source for 0.1.9, based on the
published 0.1.8.4 source. This is a source and focused-test review. It is not an
Android device acceptance report, a live-account test, or an APK release receipt.
The integration review of the Activity/session flow was performed separately
from its implementation; the reviewer also implemented the diagnostics and
document-I/O helpers and therefore does not claim an independent audit of those
two helpers.

## Findings corrected before integration

| Finding | Correction reviewed in source |
| --- | --- |
| An import review showed the resulting hidden accounts and a removal count, but did not identify accounts becoming visible again. One displayed handle could also conceal differing saved Feed/Story labels. | The review now paginates the union of the previous and incoming IDs. Each row includes its stable ID and separate Feed/Story hide, show-again, or unchanged states. Differing labels and renames are disclosed. |
| Background interruption cancelled file I/O correctly but could return with only a generic closed-preview message, even though the chosen file might be empty or partial. | The Activity retains only a coarse interrupted-save flag, discards the URI and preview, and displays the incomplete-file notice on return. Focus loss during completion follows the same conservative path. |
| Returning to the diagnostics flow could lead to the content-backup landing page. | The diagnostics landing page regenerates a fresh local report and includes any interruption notice. An old report is not silently reused. |

After those changes, the source review identified no remaining material blocker
in the reviewed local-data integration path. This conclusion is limited by the
runtime and provider acceptance work described below.

## Authority and lifecycle

[`LocalDataSession`](../extensions/extension/src/main/java/com/feurstagram/extension/LocalDataSession.java)
requires a focused, attached Settings anchor belonging to the actual native
Activity. Its single-use in-memory handoff carries an opaque sequence ticket in
the Intent, not an account ID, native session, token or preference payload. The
lease retains the original native session identity and a weak originating
Activity reference. A different session with the same numeric owner still
invalidates it. Unclaimed handoffs expire, the origin's destruction revokes the
lease, and a return to the original Activity closes a claimed lease.

[`LocalDataActivity`](../extensions/extension/src/main/java/com/feurstagram/extension/LocalDataActivity.java)
is added as a non-exported Activity in the same process and ordinary task. The
release gate checks that manifest contract. Recreation and process restoration
do not recover a consumed handoff or serialized import preview. Normal Back and
finish close the lease without presenting a false account-expiry error.

Clicks require the current page, an attached focused control, the foreground
Activity and the original session. A retained old Apply button cannot acquire a
new preview's authority. Picker results wait for resumed window focus; receiving
a file never applies its preferences. The Activity checks the original session
again before processing a result and immediately before the synchronous atomic
preference replacement. Pausing outside the expected picker handoff cancels
operations and discards actionable previews. Late callbacks are rejected by
their operation generation.

## What import/export may change

[`ContentPreferencesBackup`](../extensions/extension/src/main/java/com/feurstagram/extension/ContentPreferencesBackup.java)
exports only one owner's explicit Feed and Story maps. The schema includes the
owner ID, followed-account IDs and saved handles; the UI states that these are
personal data in an unencrypted file. It excludes credentials, session objects,
posts, messages, viewed-history entries, display settings and policy flags.

The parser bounds the UTF-8 input to 2 MiB and each channel to 10,000 entries. It
rejects malformed UTF-8, unknown or duplicate fields, duplicate IDs, invalid
types, unsupported versions, noncanonical IDs/handles and trailing input.
Imports are local snapshots, not signed identity assertions. Names are saved
labels rather than a fresh verification against Instagram; stable IDs decide
which choice is applied.

The reviewed preview is bound to the current owner and the exact previous
snapshot. [`ScopedContentMutes.replace`](../extensions/extension/src/main/java/com/feurstagram/extension/ScopedContentMutes.java)
compares that snapshot under the same lock as individual edits and writes both
channel maps in one preference transaction. Concurrent changes produce a stale
preview result. Failed or throwing commits attempt rollback; an unconfirmed
rollback quarantines the affected owner and retains the existing confirmed
policy. The path does not overwrite another account, reset viewed history, or
unlock a blocked surface. The `Config` diff for this milestone changes only the
release string.

## Redaction and document resource limits

[`LocalDiagnostics`](../extensions/extension/src/main/java/com/feurstagram/extension/LocalDiagnostics.java)
is an explicitly requested snapshot, not a logger. Its fixed field list is
limited to release, Android API, normalized language/theme, coarse account
context availability, storage/quarantine states, bounded counts and the
hide-manually-viewed flag. Unknown counts are `null`, not a misleading zero.
No identifiers, handles, media references, raw exceptions, paths, tokens,
timestamps or retained source snapshots enter the report. The translated
summary and selectable exact JSON appear before a separate Save action. The
report explicitly says network/server checks were not run.

[`LocalDocumentIO`](../extensions/extension/src/main/java/com/feurstagram/extension/LocalDocumentIO.java)
accepts bounded `content://` document URIs only. It uses `r` or `wt` with a
cancellation signal, takes no persistable grant, creates no plaintext disk
cache, and performs provider work off the main thread. Export bytes are copied
before the worker can use them. A successful result requires the stream's work,
flush when writing, and closure to finish without cancellation or error.

There is one global I/O slot without a queue, a 30-second deadline, and a
main-thread callback delivered at most once. Cancellation delivers failure
promptly while descriptor closure and the provider cancellation listener run
off main. The slot remains occupied until both real I/O and cancellation cleanup
return. A provider that ignores cancellation can therefore leave local file
operations busy until it returns or the process restarts, but cannot accumulate
replacement workers. Partial exports are not reported as successful or removed
by deleting an arbitrary provider URI.

The platform API documentation is relevant to these choices: [`ContentResolver`](https://developer.android.com/reference/android/content/ContentResolver.html)
documents provider-dependent write/truncate behavior and caller-owned descriptor
closure; [`CancellationSignal`](https://developer.android.com/reference/android/os/CancellationSignal.html)
describes invocation of a cancellation listener. The code does not run that
potentially blocking listener on main.

## Focused tests actually run

```sh
python3 -m unittest discover -s tests -p 'test_local_*.py' -v
```

Result at review: **19 tests passed**.

| Suite | Passed | Evidence scope |
| --- | ---: | --- |
| [`test_local_diagnostics.py`](../tests/test_local_diagnostics.py) | 9 | Exact allowlist, count/intersection accuracy, synthetic identity/content canaries, normalization, unavailable versus zero, quarantine, bounds, immutable copied output and complete Hebrew/English preview values. |
| [`test_local_document_io.py`](../tests/test_local_document_io.py) | 10 | Production helper with real Java worker threads and Android/provider doubles: exact-limit EOF, overflow, URI rejection, approved-byte ownership, provider failures including flush/close, partial-read rejection, busy refusal, cancellation beating queued success, timeout, ignored interruption and blocking cancellation listener. |

These 19 tests do not establish Android's actual window timing, vendor picker
behavior, cross-UID URI grants or native Instagram session resolution. The
Android smoke harness exercises production UI and document code with synthetic
identity and picker/provider fixtures; its executed outcome belongs in the
separate milestone evidence. This note does not invent or pre-approve an Android
run, a full integration run or a CI total.

## Remaining acceptance boundaries

- Review actual Hebrew/English light/dark and narrow/large-font captures,
  including the new identity/delta rows and incomplete-save notice.
- Verify Android framework lifecycle/result delivery and the same-owner session
  replacement cases in the runtime harness; test the actual installed picker
  and cross-UID document access on the owner's device before beta.
- A provider-success callback means the local stream operation completed. It
  does not attest to the provider's later replication, retention or cloud state.
- Reconfirm these classes and the non-exported Activity in the full original-base
  build. No local-data test proves live login, 2FA, social-server acceptance,
  proprietary native navigation or signed-update compatibility.
- There is no new signed APK from this review. Owner beta and its device/account
  acceptance remain separate release gates.
