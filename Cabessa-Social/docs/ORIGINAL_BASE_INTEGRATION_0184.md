# Original-base integration — 0.1.8.4

## Purpose and evidence boundaries

`scripts/check_integration.py` is the unsigned integration route. It separates
original-input verification from applying the complete current production patch
set. It never needs a release key, signs an APK, installs an app, changes patch
compatibility, or removes dependencies. Public subprocesses do not inherit the
Cabessa signing environment.

The successful source compilation, isolated native diagnostics, synthetic Android
harness, full original-base integration and ART execution answer different
questions. One does not stand in for another:

| Evidence | What it establishes | What it does not establish |
| --- | --- | --- |
| Source/bundle compilation | Current Java/Kotlin compiles and the pinned CLI loads the bundle | Native fingerprints or integrated runtime bridges |
| Earlier isolated native diagnostics | An individually selected patch emitted the inspected native instructions against the old clone | All current patches and dependencies can coexist on the original input |
| Original preflight | Exact reviewed input, every original APK signature, consistent identities/splits, pinned editor and reproducible merged hash | Any current patch has applied |
| Full unsigned integration | All 22 default patches applied together; successful full rebuilding/validation; same-output manifest, class and targeted native DEX gates | ART execution, real login, server acknowledgements or an installable update |
| Synthetic framework harness | Production UI/lifecycle behavior under controlled Android bridges | Proprietary Story, native social services or the complete patched Instagram runtime |
| ART/owner-device acceptance | Actual class loading/execution and tested device flows | Untested route inventories, devices or account states |

The previous feed-cache diagnostic explicitly omitted its player dependency and
reported missing session-owner, media-ID and author-ID bridges. The native-sheet
diagnostic also omitted the already-applied player dependency. Those results are
preserved as narrow diagnostics; they cannot satisfy the integration runner.

## Frozen original input

The new profile, `scripts/original_base_456.json`, cross-checks its hashes against
`release/0.1.6/build-receipt.json`. It has no command-line override for another
version, clone, signer, bundle hash or merged hash.

| Item | Reviewed identity |
| --- | --- |
| Package | `com.instagram.android` |
| Version | `456.0.0.53.78` |
| Architecture | `arm64-v8a` |
| XAPK | `instagram-456.0.0.53.78-arm64.xapk` |
| XAPK SHA-256 | `9258c4300623d8be1abf55e4f58061e9c622733ced66e162bd036a3a0302ee5c` |
| Base APK member SHA-256 | `193473c91721cde23b6e56ea3937e54d61d07dc68f5a6d697d0dc3ba91d89940` |
| `config.mdpi.apk` SHA-256 | `71085d860a17397f2af7836a1bfcfd925522c720a77f80c2cf16131979b0165f` |
| Merged base SHA-256 | `8c87eec48024d301baa3e8d7a4a7dbef123a5c81f9107bdb18d71b38fe8766a3` |
| APKEditor 1.4.9 SHA-256 | `a9cd40df818845456be6d696de6110c89edf4b0a0580cb83438ed6b25a366e67` |

APKEditor is available from its [official 1.4.9 release](https://github.com/REAndroid/APKEditor/releases/tag/V1.4.9).
The runner verifies the hash before executing it. Original APKs must independently
pass SDK `apksigner verify` and the reviewed official certificate allowlist in
`scripts/trusted_instagram_signers.json`. APK filenames alone never establish
identity. A bare merged APK is not accepted without the signed original bundle's
provenance.

## Run the checks

Use JDK 21 and SDK Build Tools 35.0.0. Select the editor with `APKEDITOR_JAR`.
No signing environment is required.

```bash
python3 scripts/check_integration.py preflight /path/to/instagram-456.0.0.53.78-arm64.xapk
```

This verifies both member hashes and signatures, original package/version,
consistent version codes and split roles, then merges and verifies the exact
standalone original base hash and architecture. It writes `preflight.json` and
tool logs in a new `build/integration-*` directory. It does not compile or apply
patches.

For the complete unsigned pass, also supply the public compiler environment in
[BUILD_FROM_SOURCE.md](BUILD_FROM_SOURCE.md), and Androguard 4.1.3 for the static
DEX verifiers:

```bash
python3 scripts/check_integration.py run /path/to/instagram-456.0.0.53.78-arm64.xapk
```

`run` repeats the original preflight, compiles the current production bundle and
applies it with `--bytecode-mode=FULL --validate --unsigned`. It does not use
`--exclusive`, patch exclusions, mounts, diagnostic compatibility metadata or
edited dependency lists. Own-signing-key compatibility remains disabled. The
report must name the original package/version, declare `isMount=false`, contain
exactly the successful `PATCHING` then `REBUILDING` stages, and include all 22
reviewed default patches once. Unknown, duplicated, failed or forbidden patches
are rejected.

The output is aligned and checked for absence of both v1 signature files and an
APK signing block. The final clone identity, release flags, manifest, required
defined classes, and removed extension code are checked before these verifiers
inspect that same APK:

- `verify_following_dex.py`: native request factory, argument order, nullable
  page metadata, callback bindings and production validation flow.
- `verify_feed_cache_dex.py`: strict integrated mode, including real owner,
  media-ID and author-ID bridges; no isolated-diagnostic exemption.
- `verify_native_route_dex.py`: selected-media Direct/report bridges, native host
  interception, scoped auxiliary action guard and common viewer guards.
- `verify_reel_navigation_dex.py --integrated`: five global entry guards and both
  exact guard prefixes on the four entries shared with native social sheets.
- `verify_required_bridges_dex.py`: 39 exact player-loader, social and comment
  bridge signatures, executable reviewed native references and actual member
  definitions, two native callback adapters, and three reply-parser presence
  hooks. Null/false/empty Java stubs and convincing strings alone are rejected.

The two navigation patches prepend to the same methods without a mutual ordering
dependency. Integrated inspection requires both exact reviewed prefixes in either
order, their pinned context registers, a single occurrence each, and correct
branch targets into their own continuation. It rejects a branch that skips the
other guard. The isolated verifier's original single-guard contract remains
available without `--integrated`.

The inspected methods additionally check branch and switch/payload instruction
boundaries. The native sheet host, selected Story handler and Direct auxiliary
action guard must branch to their own reviewed continuation. A target can land
on a legal instruction and still resume the wrong part of the native method.
These checks remain narrower than ART register/type/exception verification.

All DEX receipts must name the same output SHA-256. Source files, original input,
merged base, public tools and the production bundle must remain unchanged during
the run. A successful run writes `integration-receipt.json`; a failure writes
`failure.json` and deletes incomplete unsigned output APKs. `--output-dir` must
identify a new directory outside `dist/` and `release/`. Successful unsigned
output stays in the diagnostics directory and is not an installable release.

Regression checks:

```bash
python3 -m unittest discover -s scripts -p 'test_*checks.py' -v
```

## Defects exposed by the complete original-base run

The first full passes failed rather than skipping a patch or reusing the old
clone. Their reports are retained as failure evidence.

| Observed failure | Bounded correction |
| --- | --- |
| Story-viewer fingerprint matched the intended launcher plus two dashboard methods under FULL rebuilding | Pin the inspected `LX/0C3l.A06` class, signature, access flags and register layout, plus its three existing native string anchors; retain downstream navigator/commit checks |
| Tab-bar binder fingerprint matched five `View` constructors | Pin the inspected `LX/01yZ` constructor, native `tab_bar`/`tab_bar_shadow` resource lookups and unique `A09` `ViewGroup` store; keep the watcher after that store |
| After both entry guards were prepended, the global A08/A0D/A0E conditional at code unit 14 jumped by -7 into the middle of an earlier instruction; A0G also had a stale backward target | Rebind internal labels into the destination method for both common-guard insertions, preserving every opcode, predicate and register |
| Native sheet host conditional jumped 18→7 rather than 18→21; Story conditional jumped 3380→16 rather than 3380→3396 | Use the same label-rebinding API for the two nonzero insertion sites, and require the exact own-continuation destination in final emitted DEX |

The pinned patcher's plain string insertion API retained temporary-method label
locations. `addInstructionsWithLabels` explicitly binds the compiled labels into
the destination method, including when there are no external labels. The fix
changes four insertion sites across three production patch files. It does not
change compatibility, defaults, dependencies, native authentication or trust.

The bad composed output had passed the CLI's `--validate` and full DEX rebuilding.
Consequently those tool outcomes alone are insufficient acceptance evidence. The
new strict checker rejects the actual pre-fix APK's aligned-but-wrong host branch
as well as the composed common-entry error. Regression cases also reject missing
or constant-result native bridges, undefined native members, invalid payload
targets and wrong-but-aligned guard continuations.

## Local results and remaining acceptance gates

### Completed local evidence

The corrected 0.1.8.4 production bundle passed the complete unsigned route on the
frozen original input. All 22 default patches applied and all five same-output
DEX verifiers passed; 117 source-file hashes remained unchanged during the run.
The final [integration receipt](../release/0.1.8.4/unsigned-integration.json)
records the original signatures, exact inputs, tool/build hashes and every check.
The [failure audit](INTEGRATION_FAILURE_AUDIT_0184.json) preserves the failed
fingerprints, actual bad branch destinations and negative control.

| Local artifact | SHA-256 |
| --- | --- |
| Production patch bundle | `134b34b54f98243102e3aec32cca6807ec76b1d25ee68ff5fb1c3c59ce42e13a` |
| Verified unsigned integration APK | `b117f2fb224e1ee135733fe7d3719524c273d5c5504055f1759001a66b9a486d` |

The 39 selected-player/social/comment bridge bodies resolve 86 native members.
Both callback adapters and all three reply-parser presence hooks are present.
Branch/payload alignment covers 52 inspected methods, with exact continuation
checks for the composed guards, native host, Story and Direct auxiliary action
boundary. The script regression suite passed 45 cases. This is static evidence;
the unsigned output is not offered as an installation or an update.

The [final native security comparison](NATIVE_SECURITY_AUDIT_0184.json) resolves
backup, data-extraction and network-security XML through both APK resource tables.
Their configurations and canonical policy trees match the original. `allowBackup`
remains true; debug mode remains false; the clone explicitly sets `testOnly=false`.
Across five inspected native classes, all 67 method signatures and access flags
match. Sixty-six instruction streams match after reference/opcode-width
normalization, including all 42 login/challenge methods. The one remaining
MainSession URL-handler difference is an unreachable alignment `nop` before
sparse-switch data; removing that padding and remapping instruction targets makes
the streams identical. The raw difference and bounded equivalence check are
retained in the receipt. This does not establish successful authentication.

### Still required

Full static integration must be followed by actual ART loading/execution with
all native bridges present. Real login and 2FA, logout/login to the same numeric
owner, account changes, notifications and external links require the integrated
app. Unchanged inspected login/challenge method bodies in an isolated diagnostic
are narrower evidence than successful authentication.

The owner-device pass must check a real Story with audio while entering the
isolated player, paused return from native social sheets, cold/prewarmed feed
caches, entirely hidden pages, pagination and large-text/RTL/keyboard behavior.
Native Direct/report launch is not a server receipt. No live message, like,
comment or report is submitted by this runner.

The earlier native security audit observed `allowBackup=true`, native rules that
include only `autobackupprefs`, and mixed native cleartext policy. The final static
comparison above confirms those policies remain in the integrated 0.1.8.4 APK.
Actual vendor backup/restore and traffic checks remain separate. Do not describe
backup as globally disabled or all native traffic as covered by extension rules.

The release-key and signing-identity check belongs to the deferred signed beta
pipeline after these gates. No successful unsigned receipt authorizes an APK to
replace the owner's installed app.
