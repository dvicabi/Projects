# Cabessa Social 0.1.8.4: content layout, dialog ownership and original integration

This is a source milestone. The last signed installable APK remains 0.1.6;
the owner beta remains deferred to 0.2.0. No release signing key is needed by
this milestone's unsigned integration path.

## Changes completed in source

### Compact content management

The default page contains the title, a 48dp options icon, one search/load row,
Following/Hidden tabs, status/counts and the account choices. The long explanation
and manually-viewed filter live in an explicitly opened options panel. A selected
filter, partial list, native failure or invalid saved state stays visible when
that panel is closed. The first-load empty state retains an explicit load button.

All Feed/Story/Both state, atomic Both persistence, account ownership, pagination
and retry behavior are unchanged. Ordinary rows no longer repeat explanatory
lines; inactive pagination controls are hidden. Search still applies only to
loaded or locally hidden accounts and is labelled accordingly.

### Player window ownership

More, Caption and Creator now share an owned secondary-dialog field. Pause,
destroy and session-identity expiry dismiss it. A callback must come from the
current showing focused dialog and current viewing identity. Old callbacks
cannot close a newer window or mutate the clipboard after return.

Copy follows the same pending-action/focus checks as the other menu actions.
Opening, closing or returning from a secondary window does not request autoplay.
Native Direct/Report authority records an actual player pause; return revokes
both consumed and still-pending launches. An initial resume or unrelated
Activity lifecycle event does not cancel a valid pending route.

### Original-base and report gates

`scripts/check_integration.py` provides separate original-input preflight and
full unsigned integration. It accepts the frozen original XAPK only, verifies
both APK entries, their official common signer and exact package/version/split
identity, then reproduces the reviewed merged APK with the pinned APKEditor.

The run compiles the current production bundle without removing dependencies,
applies all default patches with FULL bytecode and fingerprint validation, and
checks the shared output. Two independent native route guards must both exist
in either reviewed safe order; their branch targets and original continuation
are checked. A clone or an isolated-patch diagnostic is never substituted for
original provenance.

Release reports now require the original package/version, `isMount=false`,
ordered PATCHING/REBUILDING stages, all 22 default patches and no duplicate,
unknown or failed patch. This closes false-success cases in the older report
validator. Signed release gates remain separate.

The first exact-base runs exposed two ambiguous fingerprints: the Story launcher
matched three methods and the tab-bar binder matched five constructors. Both now
require their inspected original descriptor, registers and semantic anchors.

Emitted bytecode then exposed six wrong branch targets at four insertion sites:
the four composed global viewer guards, the native sheet host after `super`,
and the organic Story sticker interception. Plain snippet insertion retained
temporary-method label addresses. Those insertions now use the API that rebinds
internal labels to the destination method. Both blocking conditions remain;
checks require the intended continuation, not just an aligned instruction.

A fifth output verifier checks 39 exact loader/social/comment bridge contracts,
their native references and target definitions, callback adapters and reply
presence hooks. Null/false stubs, string-only spoofs and invalid continuations
are rejected. This is structural verification, not proof of live server behavior.

## Verified results

The tested source is commit
[`3b98fb6`](https://github.com/dvicabi/Projects/commit/3b98fb626f4bc9ba15533bd6e1d4fa90538d5f0c).
All 117 source-snapshot hashes match that commit. Later publication changes add
documentation and evidence only.

| Gate | Result | Scope |
| --- | --- | --- |
| Source/JVM and transport regressions | 120/120 passed locally and in CI | Source behavior and negative controls |
| Release/integration rejection tests | 45/45 passed locally and in CI | Provenance, report, bridge and branch gates |
| Production compilation | 67 Java and 26 Kotlin sources | The compiled bundle loads in the pinned CLI |
| Original-base integration | 22/22 default patches; five DEX verifiers | One FULL/validate unsigned output, with unchanged source snapshot |
| Android framework scenarios | 14/14 passed | Actual Activity/MediaPlayer/windows with synthetic media and identities |
| UI render matrix | 72 renders plus three player images | Hebrew/English, per-app/system locale, light/dark, 360dp/320dp and 130% text |

[Source/full-integration CI](https://github.com/dvicabi/Projects/actions/runs/46610695232)
and [Android CI](https://github.com/dvicabi/Projects/actions/runs/46610695257) both
passed. The downloaded CI patch bundle is byte-identical to the local bundle.
The separately built unsigned APKs have the same SHA-256. All 39 reviewed native
bridges and 86 native member definitions were resolved; callback/presence hooks
and the required semantic branch continuations passed on that same output.

These counts are separate categories, not one aggregate claim of device coverage.
The modified Instagram APK has not been signed, installed or executed by ART.
No live account requests or social mutations were performed.

The exact original XAPK was restored and checked against the historical SHA-256
`9258c4300623d8be1abf55e4f58061e9c622733ced66e162bd036a3a0302ee5c`.
Preflight reproduced merged SHA-256
`8c87eec48024d301baa3e8d7a4a7dbef123a5c81f9107bdb18d71b38fe8766a3`.

The first Android CI execution passed all 14 framework scenarios and both
36-render UI passes, but export of the narrow evidence was truncated; the job
correctly failed. Export now hashes one private-app snapshot, retries only its
transport, and publishes files after complete staged extraction. Nine regression
tests cover truncation, hash/command failure and preservation of failed results.
The corrected run exported both snapshots with matching remote/local hashes on
the first attempt. All 75 named PNG captures decoded successfully. Normal-size images
and all 18 narrow default/options/choice captures were visually reviewed. The
first account's three choices are visible before scrolling; long labels stack
without horizontal clipping, and the fixed footer stays outside the scroll area.

The preserved initial failure is run
[`46607601742`](https://github.com/dvicabi/Projects/actions/runs/46607601742);
it is not reclassified as successful. The two fingerprint failures and the actual
bad-bytecode negative control are recorded in the
[failure audit](INTEGRATION_FAILURE_AUDIT_0184.json).

## Static security and privacy preservation

Backup, data-extraction and network-security resource configurations and canonical
policy trees match the original. `allowBackup=true` and `debuggable=false` are
preserved; `testOnly` is explicitly false. This preserves the inspected policy;
it is not a backup/restore or traffic test.

Five native classes retain all 67 method signatures and access flags. Sixty-six
normalized instruction streams are unchanged, including all 42 inspected login
and challenge methods. One main URL-handler method differs only by a reviewed
unreachable switch-alignment `nop`; it was not a branch target, and its remaining
instructions/targets match after removing that padding. See the
[final native preservation audit](NATIVE_SECURITY_AUDIT_0184.json).

Permanent receipts and 12 representative UI images are linked from the
[publication record](../release/0.1.8.4-PUBLICATION.md). The Android receipt lists
the hashes of all 75 images; the complete temporary CI archive is separate from
the representative images committed to the repository.

## Remaining acceptance and next steps

1. Continue 0.1.9 onboarding: explain the allowed surfaces, single-video behavior
   and Feed/Story/Both choices directly in the app.
2. Add bounded local preference export/import with schema validation, preview
   and account-safe application; never include credentials, sessions or content.
3. Add voluntary redacted diagnostics useful for reproducing an actual failure.
4. Before the signed 0.2.0 owner beta, validate real login/2FA, native Story audio,
   native share/report Back paths, social actions, notifications, ART execution
   and install/update compatibility with the original release key. Static
   bytecode and synthetic fixtures do not close those device gates.

No full-profile pager, unsupported comment action or blocked feed is enabled by
this milestone. Child-to-child replies, attachments and comment editing/deletion
still require explicit implementation before they can appear as working controls.
