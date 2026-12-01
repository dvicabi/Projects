# Cabessa Social0.1.8.4: content layout, dialog ownership and original integration

This is a source milestone. The last signed installable APK remains0.1.6;
the owner beta remains deferred to0.2.0. No release signing key is needed by
this milestone's unsigned integration path.

## Changes completed in source

### Compact content management

The default page contains the title, a48dp options icon, one search/load row,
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
ordered PATCHING/REBUILDING stages, all22 default patches and no duplicate,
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

## Verification status

Local source verification passed 120 tests. Release/integration rejection
verification passed 45 tests. All 67 Java and 26 Kotlin production sources compile,
and the resulting bundle loads through the hash-pinned Morphe CLI. The separate
synthetic Android harness also compiles.

The exact original XAPK was restored and checked against the historical SHA-256
`9258c4300623d8be1abf55e4f58061e9c622733ced66e162bd036a3a0302ee5c`.
Preflight reproduced merged SHA-256
`8c87eec48024d301baa3e8d7a4a7dbef123a5c81f9107bdb18d71b38fe8766a3`.

The first Android CI execution passed all 14 framework scenarios and both
36-render UI passes, but export of the narrow evidence was truncated; the job
correctly failed. Export now hashes one private-app snapshot, retries only its
transport, and publishes files after complete staged extraction. Nine regression
tests cover truncation, hash/command failure and preservation of failed results.
Normal-size visual inspection passed; narrow visual review and final full
integration/CI outcomes remain pending at this corrected source checkpoint.

## Remaining acceptance and next steps

1. Complete the full unsigned original-base pass and inspect all same-output
   native bytecode contracts. Preserve failures and fix their actual cause.
2. Execute14 real Android framework scenarios and72 UI renders with synthetic
   identities/media; review Hebrew/English, light/dark,320dp and130% text.
3. Keep login/2FA, live Story audio, real native share/report Back behavior,
   comments/mutations, notifications and install/update compatibility as owner
   device gates. Static bytecode and synthetic fixtures cannot prove them.
4. Continue0.1.9 onboarding, bounded local preference portability and voluntary
   redacted diagnostics after the outstanding integration defects are resolved.

No full-profile pager, unsupported comment action or blocked feed is enabled by
this milestone. Child-to-child replies, attachments and comment editing/deletion
still require explicit implementation before they can appear as working controls.
