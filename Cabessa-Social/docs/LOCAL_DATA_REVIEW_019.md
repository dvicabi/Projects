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

## Review scope and remaining acceptance boundaries

- Visual review is complete for all 37 new normal-width and 37 new narrow
  large-font UI captures, plus the recorded Settings/content regression spot
  checks. This covers corrected Hebrew handle identity/delta rows and both
  themes. Interruption/warning behavior is tested; not every failure state has
  a dedicated screenshot. The final review scope is recorded below.
- The synthetic Android framework lifecycle/result and same-owner session
  replacement cases passed in the automated checkpoint below. The actual installed picker
  and cross-UID document access still require the owner's device before beta.
- A provider-success callback means the local stream operation completed. It
  does not attest to the provider's later replication, retention or cloud state.
- The checkpoint's full original-base build verifies these classes and the
  non-exported Activity. No local-data test proves live login, 2FA,
  social-server acceptance, proprietary native navigation or signed-update
  compatibility.
- There is no new signed APK from this review. Owner beta and its device/account
  acceptance remain separate release gates.

## Failures found by the first actual integration and Android runs

The first published 0.1.9 source was
`11d1b64c8de249244bfedf0669f0feaba1e1e973`. Its subsequent runs found two defects
that the preceding source/JVM review did not catch. They remain recorded as
failures in the [development failure audit](../release/0.1.9/development-failures.json),
including actual report/log hashes and the Android artifact digest.

### Native resource rebuild

The [first source/integration job](https://github.com/dvicabi/Projects/actions/runs/46619119186/job/142543882479)
passed 159 source tests and 55 script-gate tests, then failed the original APK
rebuild. Its local reproduction applied all 22 patches, reported no failed
patch, and nevertheless had `success: false`: `PATCHING` succeeded and
`REBUILDING` failed on the undefined `cabessa_social_background` color in
`res/values/cabessa_social_brand.xml`. Passing patch application or unit tests
was therefore insufficient evidence for a successful integration.

The correction registers all three Cabessa resource IDs through the native
public-ID manager, checks that existing IDs remain unchanged, and merges the
reviewed color into canonical `res/values/colors.xml`. The REAndroid encoder
could not classify the color in the custom values filename. An isolated real
Morphe/REAndroid fixture passed both full and on-request resource encoding, with
the three original fixture IDs preserved and three new IDs allocated. That
synthetic fixture has no DEX and is not a substitute for full original-base
integration or installed launcher acceptance.

### Real Android Activity startup

The [first Android job](https://github.com/dvicabi/Projects/actions/runs/46619119121/job/142543882230)
crashed in its main, recovery and narrow phases. Each instrumentation log
reported `Process crashed`, and none produced a smoke-result JSON. The actual
exception was `getResources() or getAssets() has already been called` from
`LocalDataActivity.onCreate` calling `applyOverrideConfiguration` after Android
had already accessed Activity resources.

The correction creates the configured base context in `attachBaseContext`,
before resource resolution. The early lookup returns only copied appearance;
the single-use launch ticket remains independently claimed and checked in
`onCreate`. This changes configuration timing without granting preference or
session authority to an unclaimed launch.

All three failed-run evidence exports were verified on their first transport
attempt. That establishes faithful collection, not instrumentation success.
Partial screenshots do not establish that the baseline or new checks passed.
The artifact ZIP is `15471913430`, SHA-256
`3da184b2a3ab978c737e09fe185b87966765602c81845604de882e9b7309be0f`.

Both corrections were published in
`c30928a27d03bd8b1af9575e992560d78c4128d6`. When this failure audit was recorded,
the corrected local integration and CI runs
[source/integration](https://github.com/dvicabi/Projects/actions/runs/46620364944)
and [Android](https://github.com/dvicabi/Projects/actions/runs/46620364957) were
still running. This section assigns no successful outcome to them. Their
completed results require separate receipts; they cannot retroactively change
the failed status of the initial jobs.

### Second Android startup failure after the resource correction

The subsequently completed
[`c30928a` source/integration job](https://github.com/dvicabi/Projects/actions/runs/46620364944/job/142548200818)
succeeded. The corrected local full-original integration also completed all 22
patches, five same-output DEX checks and compiled launcher-branding verification.
All 132 recorded source hashes were independently compared with that commit and
matched. Its unsigned output SHA-256 was
`d435756390729ebb59cb445a86f0519f605eee935ae0ff3cffe98f0dc8cf325a`.
This is static integration evidence; the receipt records no signing or ART
execution.

The corresponding
[second Android job](https://github.com/dvicabi/Projects/actions/runs/46620364957/job/142548200279)
still failed. Main, recovery and narrow instrumentation again crashed without
a smoke-result JSON, this time for a different reason: API 35's
`PhoneWindow.getInsetsController` dereferenced a null `DecorView` when
`LocalDataActivity.styleWindow` ran before content installation. The earlier
appearance-context fix had not established the required window initialization
order.

The production correction moves `styleWindow` after `showHome` or
`showDiagnostics` has installed the content, and explicitly obtains
`Window.getDecorView` before requesting the insets controller. It does not
bypass the single-use launch ticket, account checks or instrumentation. At the
time this second failure was recorded, the next source publication and runtime
outcome were still pending.

The second artifact is `15471903943`, ZIP SHA-256
`45781dd8ca796ac2a0c19ea4b704e4a77c166bcd9a5586aed7c019670f1c3259`.
Its three evidence exports were again verified on the first attempt; none
contained a completed smoke-result JSON. These failed runs establish why actual
Activity startup remains a required runtime gate: compilation, isolated JVM
doubles and full static original-base integration do not execute Android's
resource/window initialization behavior. The source job's success does not
change the Android job's failed status.

## Passed automated checkpoint after both startup corrections

Source `24663676f1ddcde711378ec98785b48109f75120` completed both
[source/integration CI](https://github.com/dvicabi/Projects/actions/runs/46621575498/job/142552384954)
and [Android CI](https://github.com/dvicabi/Projects/actions/runs/46621575761/job/142552386616)
successfully. This update is based on the completed job states, downloaded raw
receipts and result files, not the earlier pending-run predictions.

The source job passed **159 source tests and 55 script-gate tests**, compiled
74 Java and 27 Kotlin source files, and completed all **22 patches**, **five
same-output DEX checks** and launcher-branding verification covering 16 launcher
components. All 132 integration source hashes were independently compared with
the published commit and matched. Their canonical snapshot SHA-256 is
`a7db97984cc4befd9f76eabed7dd29ff40e3924484c6600038b2687d66a99986`.
The unsigned output SHA-256 is
`ee6864255a1ba111959af75805861e16d71376fe091cd670de4d94ae5fefb2c5`,
and the compiled patch bundle SHA-256 is
`5e3182f94d71100358516a1d6e9df4ab691babaf482b229c3eb6160c46ebaa3a`.

The completed main Android result records **23 passed framework checks** and
76 named captures: three player captures and 73 UI captures. The narrow result
records a passed render run with **73 UI captures and no additional framework
cases**. The combined total is therefore **146 UI captures, or 149 named
captures including the three player captures**. All named files were present;
this is not a claim that every image has different pixels. Both evidence
transfers were verified on their first attempt.

Those framework checks exercise real Android Activities, window lifecycle,
MediaPlayer, local preference storage, document Activity results and
ContentResolver I/O. Native account identity, media resolution and the private
picker/provider remain synthetic. Same-UID document access does not establish
vendor-picker or cross-UID grant compatibility. The successful runtime checks
now cover the Activity startup paths that exposed the two earlier defects.

The independently hashed checkpoint Android archive is
`f33e5bfec23af9a3d75e8e1d0ccce5813aef7d60e0cd3e093270cd5b9adbb780`.
The [failure audit](../release/0.1.9/development-failures.json) contains the
corresponding result, transport, integration and bundle archive hashes. When
this checkpoint update was first written, visual review of the captures was still
in progress; no completed visual-review claim is made here. That outcome belongs
in the final publication evidence once actually completed.

All three historical failures remain recorded as failed. The later successes
verify the corrective source; they do not rewrite those earlier outcomes.
There is still no signed APK or owner live-account/device acceptance implied by
these results.

### Visual finding at the 2466367 checkpoint: Hebrew import-rename direction

Visual review subsequently found a material mixed-direction text defect in the
same `2466367` checkpoint. In `LocalDataActivity.handleDetail`, the leading `@`
of the old handle moved away from that handle in the Hebrew rename detail. The
normal capture placed it beside the other label; the narrow large-font capture
also wrapped the old/new labels with the stray marker in the Hebrew text run.
This makes a change that the user must review harder to interpret correctly.

The defect was confirmed in the actual
`backup-import-accounts-he-light.png` and
`backup-import-accounts-he-light-narrow.png` captures. Their hashes and the open
finding are recorded in the [failure audit](../release/0.1.9/development-failures.json).
CI success, text-presence checks and completed screenshots remain valid evidence
for their own scopes, but did not establish correct bidirectional rendering.

The affected checkpoint was therefore **held from final milestone publication**.
The production text
correction and assertions against actual Android `Layout.isRtlCharAt`
directions have been published as
`7c74d38a6e1c6690900a67986353e3595ca41163`, tree
`00d92be1eba1a5359c9d5a18de17dd409a4ca90e`. Handle and rename runs now use
presentation-only LTR isolates; stored/exported handles are unchanged. The
Hebrew onboarding note also explicitly uses the locale's start alignment.

The runtime harness checks the leading `@` direction for old/new and differing
per-channel handles. Its Hebrew negative control removes only the isolates,
requires the old ordering defect to reappear in the real TextView layout, then
restores the production text and rechecks it. Narrow large-font rendering also
verifies that the final guide note can be scrolled fully above the fixed action
footer. Captures wait for the previous production Toast to expire before the
harness changes locale or theme; the actual application message is preserved.

The corrective
[source/integration job](https://github.com/dvicabi/Projects/actions/runs/46623739879/job/142559915788)
and [Android job](https://github.com/dvicabi/Projects/actions/runs/46623740241/job/142559918056)
have now completed successfully. Their independently checked results are
recorded below. Renewed inspection of the corrected captures has also passed
within the final visual-review scope described at the end of this note.

### Corrective revision: completed automated validation

The downloaded `7c74d38` receipts and completed CI job states confirm another
**159 source tests and 55 script-gate tests**, compilation of 74 Java and 27
Kotlin files, all **22 original-base patches**, **five same-output DEX checks**
and branding verification for **16 launcher components**. All 132 integration
source hashes matched the published corrective commit. The canonical source
snapshot SHA-256 is
`2fc8e1b46af1373d019a3aa1beb5c09aa5018754b819a85ea510c12fa0632446`.
The unsigned output SHA-256 is
`6f80f624fb75434f1d67c7061f195fb3274d93b895157442989bef05023a5558`,
and the patch bundle SHA-256 is
`6db668c5502738636c42869eeae7e2e371c8c6f80cc4fd2c57f0694d9e5b5daa`.

The new Android artifact contains passed main and narrow result JSON files.
Main records **23 framework checks and 76 captures**, including three player
captures; narrow records **73 captures and no additional framework cases**.
All 149 named capture files are present, representing 146 UI captures plus
three player captures. The bidi direction assertions and actual unisolated
negative controls execute inside those render matrices; they are not counted
as extra framework cases. The 73 production-source hashes recorded by the
Android harness also matched the corrective commit. Both evidence transfers
were verified on their first attempt.

| Corrective artifact | ID | ZIP SHA-256 |
| --- | ---: | --- |
| Original integration reports | 15473773033 | `035311dc30bc91eaeb6434167145a7901c10dd8f2f115bdb443b2cd91651b633` |
| Compiled patch bundle | 15473413424 | `68bb3cffef97d0e45c7a84e624b207407e191bd4c9dc90852edff011d3ecfdeb` |
| Android results and captures | 15475100998 | `8ed61e8adf8ca4fec0cd52a4165c9d1f9b7e5bef9623cacbe42d45ed83bc6379` |

These digests were recomputed from the downloaded archives. The previous
`2466367` result remains a passed automated checkpoint with its recorded visual
defect; the three earlier failed jobs remain failures. The latest automated
result is now `7c74d38`, with the completed visual-review scope below. Actual
vendor-picker/cross-UID access, live Instagram behavior and a signed owner APK
remain outside these synthetic runtime and unsigned static integration checks.

### Final visual review and source-evidence readiness

Fresh inspection of the `7c74d38` captures passed: the normal-width reviewer
checked all **37 new UI captures**, and the narrow large-font reviewer checked
all **37 new UI captures**. The scope includes onboarding, backup and import
review, the exact diagnostic preview and actual application branding. The
Hebrew import details were also inspected at full size in light and dark
themes. The old and new `@` markers now remain attached to their Latin handle
runs, including when the rename wraps.

Additional regression spot checks covered `settings-he-light.png`,
`settings-he-dark-narrow.png`, `feed-he-light-narrow.png` and
`backup-import-accounts-he-light.png`. These captures were clear and not
obscured by a Toast left over from another scene. This is a scoped visual review
of the new UI and selected existing screens, not a claim that every one of the
146 UI images was individually reviewed. Separately, all **149 named PNGs**
were decoded successfully and contain **131 distinct SHA-256 values**.

The Hebrew light narrow third-step guide capture shows a lower scrolled view
with the complete final storage note; its Hebrew dark counterpart shows the
upper view. They are not described as identical initial-scroll states. The
actual Android reachability assertion passed: the final note can be scrolled
fully above the fixed footer while both action buttons remain fully visible.
Interruption and warning behavior has runtime coverage, but every warning
variant is not represented by a dedicated screenshot.

The visual finding is now **closed for the corrected `7c74d38` source only**.
Its previous `2466367` evidence retains the defect, and the three earlier
failed jobs remain failed. The published corrective source and its collected
evidence are ready for the 0.1.9 source-milestone publication. This readiness
does not include an APK release, a vendor-picker/cross-UID acceptance claim or
owner live-account/device acceptance.
