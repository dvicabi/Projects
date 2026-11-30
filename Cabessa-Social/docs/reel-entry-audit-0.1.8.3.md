# Reel entry and account ownership audit — 0.1.8.3

## Scope and evidence

This source milestone was inspected against the existing Cabessa Social 0.1.6
APK, based on Instagram **456.0.0.53.78**. Its SHA-256 is
`8853331a7899bd84eb3ad28e3b89379ee283f6706d34aa269055b45c8ece7752`.

The changes address two concrete gaps: a cached native Clips viewer could still
open a pageable shell despite media/network blocking, and a selected Reel's
request or saved CDN URL could outlive the session that selected it. The new
guard prevents the four inspected common native viewer entries and a separate
Reel URL fragment launcher; the isolated player
now requires a live, matching source Activity/session throughout its lifetime.

The native guard has an isolated unsigned patch diagnostic and emitted-DEX
verification. The loader, player, handoff and URL boundaries have deterministic
JVM tests. These establish bytecode/control-flow behavior. They do not establish
live Instagram acceptance or complete device coverage of every notification,
deep-link or account-switch route. Android framework results belong to the
separate smoke receipt; synthetic sessions there must not be described as a
live Instagram account test.

## Entry-point matrix

| Entry | Status in this milestone | Boundary and remaining work |
| --- | --- | --- |
| Selected Reel attachment in Direct | Supported isolated entry in source | The inspected selected-ID/shortcode navigator is consumed before its native pager branch. The actual focused source Activity and exact session must match. One selected ID is freshly resolved; failures remain unavailable. Live native attachment acceptance remains a device check. |
| CLIPS reshare sticker in a Story | Supported isolated entry in source | Only the inspected `ProductType.CLIPS` branch is intercepted. `Interactive.A1k` is used, with `A1l` only when the primary is null. The source must finish its actual `onStop` stack before lookup/decoder preparation. Invalid primary IDs are never replaced with a different fallback item. |
| Cached native Reel object passed to `SingleReelPlayer.open` | Guarded | Its URL is never trusted directly. Numeric media ID and author ID form a canonical selection that must pass a fresh lookup in the source session. No additional native caller was added for this helper. |
| Direct Reel URL, including native external URL handlers | Guarded at the inspected common Clips entry and separate URL viewer launcher; isolated URL playback pending | A route reaching `LX/00qY.A08/A0D/A0E/A0G` or `LX/0XcO.A02` is consumed under the fixed Reels-blocked policy. An arbitrary `ClipsViewerConfig` is not converted into a selected-player request. This is **not** a claim that direct URLs open in the isolated player, or that every URL variant has been traced. |
| Reel opened from a push notification | Guarded at the inspected common Clips entry; isolated notification playback pending | The same native entry guard prevents the inspected viewer paths. Notification parsing, account selection and all alternative dispatch paths still require an end-to-end device audit. Ordinary notification handling is not globally intercepted. |
| Common native Clips launch, modal launch, for-result launch and prefetch | Guarded | All four pinned entries return before constructing/prefetching the native viewer. The gate has no toast, Activity launch, request or recurring UI side effect, including prefetch calls. |
| Reel URL's direct fragment navigation | Guarded | The audit found an alternative route that bypassed the four common launchers: `LX/0XcO.A02` → Reel-only `LX/06ZS.A04` factory → `LX/09Co.A08`. A fifth guard consumes the void launcher before fragment construction. The factory is preserved, avoiding a null-fragment crash. |
| Ordinary post URL, image, carousel or non-CLIPS Story action | Existing native path retained | This patch does not add a general URL or post interceptor. The inspected `MediaExternalUrlHandlerActivity` method bodies are unchanged in the isolated diagnostic. A native path that explicitly chooses the Clips viewer is still subject to its viewer boundary. |
| Login, logged-out redirect and challenge/2FA handling | Preserved | No global authentication interceptor was introduced. The inspected main-session URL, logged-out app and challenge Activity method bodies are unchanged in the isolated diagnostic. Successful login/2FA has not been exercised against an account. |
| Native full creator profile or a different Reel from profile/audio/discovery | Pending by design | The selected player does not grant unrestricted native profile or Reel navigation. Existing owned social-sheet protections remain separate from the new global viewer guard. |

Blocked URL/notification viewer launches still need an explicit device review of
their surrounding loading/error/back states. A prevented pager is not evidence
of a finished user experience at every entry point. Restoration of existing
native fragments and alternative Clips-tab/audio/effect dispatch paths are not
claimed as exhaustively covered by these five entry guards.

## Ownership and selected-media fixes

`SharedReelLoader.open` unwraps the actual caller Activity. It does not fall back
to the last resumed Activity. It captures the session and numeric owner before
queuing work and revalidates the same Activity, session object and owner before
launch. A replacement session for the same account is a different owner of the
operation. An unfocused source cannot initiate a player launch.

The one-item network capability now requires an identity predicate; the old
overloads that silently created an unowned grant were removed. The capability
still requires the exact selected `clips_media_ids`, fresh module token,
Instagram HTTPS origin and `/clips/items/` path, with no cursor or duplicate
query parameter. It is revoked on completion, cancellation, timeout and failed
ownership. Once a check revokes it, restoring the old session cannot resurrect
that grant.

The result must remain foreground-owned and correspond to exactly one selected
media result. Duplicate selected results, conflicting author suffixes and
malformed IDs fail. Before reading the private CDN URL, `SingleReelPlayer`
rechecks the exact source session and a canonical media/author pair. A failed
social controller does not leave an otherwise playable private URL behind.
Cached creator data is attached only after this selected-media boundary.

The handoff snapshots the source Activity's session and owner, keeps observing
the source after its stop barrier, and revokes if the source is destroyed,
resumes underneath the player, ends its session, or exposes a replacement
session. This also covers a source that resumes **before** the queued stop
completion runs; that callback can no longer certify a resumed source. A focused
regression reproduced the incorrect authorization before this fix and passed
after it. The Activity checks this live handoff before preparing or starting
media, on resume, in preparation callbacks and during playback. Expiry releases
media and clears source URL, creator data, pending lookup and social authority.

The saved `sourceStopped` shortcut was removed. Same-process recreation can use
the still-live handoff; process restoration without it cannot play a saved CDN
URL and instead asks the user to reopen the selection. The added Android smoke
case launches an intent whose handoff has already closed. It is a stale-intent
test, **not** a real process-kill test.

`SingleReelSource` retains the existing signed HTTPS query and restricts URLs to
the accepted Instagram/Facebook CDN domains, with no credentials, nonstandard
port, fragment, file/content scheme or cross-domain redirect permission. No
change to that policy was needed in this audit.

## Exact native guard

`ReelNavigationGuardPatch.kt` is independent of the selected-player patch. It
checks the exact public method descriptor, static/instance layout, register
count and native string anchor before inserting a zero-argument call to
`ReelNavigationGate.blocksNativeViewer()` at the first instruction.

| Native method | Inspected role | Registers | Layout |
| --- | --- | ---: | --- |
| `LX/00qY.A08(Context, ClipsViewerConfig, UserSession)` | `ClipsPluginImpl.maybePrefetchClipsViewer` | 23 | Static |
| `LX/00qY.A0D(View, FragmentActivity, ClipsViewerConfig, UserSession, Z, Z, Z)` | `launchClipsViewer` | 16 | Static |
| `LX/00qY.A0E(FragmentActivity, ClipsViewerConfig, UserSession)` | `launchClipsViewerModal` | 11 | Static |
| `LX/00qY.A0G(Fragment, ClipsViewerConfig, UserSession, I, Z)` | `launchClipsViewerForResult` | 15 | Instance |
| `LX/0XcO.A02(Bundle, FragmentActivity, UserSession)` | Direct Reel URL fragment construction/navigation | 5 | Static |

The gate returns the fixed `Config.isReelsBlocked()` policy. It does not inspect
an arbitrary viewer configuration, infer a selected media item or dispatch a
replacement route. If the pinned native contract changes, patching fails.

The fifth boundary additionally requires the exact native factory/navigation
calls and the factory's `clips_viewer_` and
`ClipsViewerLauncher.ARG_CLIPS_NO_PARENT_CLIPS_TAB` anchors. The inspected factory
constructs `LX/08NU` or `LX/06ZV` directly; guarding only `LX/00qY` would miss this
path. The change is at the Reel-specific void launcher, before the factory, and
does not modify a generic fragment return value or the ordinary post URL host.

## Verification and limits

Focused JVM coverage includes **19 tests** across `test_shared_reel_loader.py`
(6), `test_single_reel_player.py` (3), `test_single_reel_lifecycle.py` (8),
`test_shared_reel_gate.py` (1) and `test_single_reel_source.py` (1). These cover
same-owner session replacement, logout and getter failure, queued stale
callbacks, exact origin, source stop/destroy/resume, malformed shortcode/ID,
wrong author, missing social ownership, URL validation and cancellation.
The existing response-filter suite also passes after its explicit synthetic
grant update. This is a count of test methods, not a count of live UI scenarios.

The isolated diagnostic changes only clone compatibility metadata in the
compiled bundle and enables exactly **Block native Reel navigation**, with
`--exclusive --unsigned --bytecode-mode=FULL --validate`. It does not reapply
the existing Direct/Story or social-route patches to the already-patched input.
Its output is diagnostic evidence and is not a complete or signed release.

`scripts/verify_reel_navigation_dex.py` verifies the five actual leading guards,
their blocked return and unblocked branch, the fixed policy and side-effect-free
gate. With `--baseline`, it compares resolved references and branch destinations
to confirm that the original five launcher bodies, unchanged Reel fragment
factory and inspected post/login/challenge handler bodies are preserved beyond
those leading guards. Both negative controls were rejected: the original APK
without the gate, and the earlier four-guard diagnostic that lacked the newly
identified `LX/0XcO.A02` protection.

See [reel-navigation-diagnostic-0.1.8.3.json](reel-navigation-diagnostic-0.1.8.3.json)
for exact hashes and the emitted-DEX result. Reproduction:

```bash
PYTHONPATH=/path/to/androguard-4.1.3 python3 scripts/verify_reel_navigation_dex.py \
  /path/to/navigation-diagnostic-unsigned.apk \
  --baseline /path/to/cabessa-social-0.1.6.apk \
  --output /path/to/navigation-verification.json
```

The remaining acceptance work is native Android route/back-state testing,
actual account switching and process restoration, followed by device tests for
Story/player audio and selected social actions. No live like, follow, message,
comment or report was issued by this audit.
