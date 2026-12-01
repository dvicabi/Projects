# Changelog

## 0.2.0-beta.1: signed owner beta and scoped automatic permission offers

- Package all source milestones since 0.1.6 into an owner-only signed APK; retain package, original owner certificate and higher Android versionCode 386214582.
- Stop the recurring discovery/friending contacts offer; skip exactly four standalone contact-invite variants and the location onboarding step in the native queue.
- Bypass three automatic FriendMap offer blocks while retaining data loading, state/observers and explicit manual actions. Keep mixed contact/notification/location screens and real permission results unchanged; recurring mixed-screen behavior remains an owner acceptance item.
- Pin three native retained bodies and 47 unchanged permission/manual/caller methods. Require six emitted DEX verifiers on the unsigned integration and again on the final signed APK.
- Sign only the exact successful integration/source snapshot with the existing owner key; preserve all 18,238 application entries, separately record removal of the exact old 32-byte SourceStamp digest, and publish atomically after complete verification.
- Preserve beta release labels in redacted diagnostics. Pass 160 source + 93 gate tests, full 23-patch integration and 23 synthetic Android cases; 146 UI renders and three player captures are separate from behavioral test counts.
- Record the rejected mixed-width jump and over-strict signature-metadata comparison, their evidence and narrow corrections. The signed APK has not yet passed installation or live-account acceptance on the owner's device.


## 0.1.9: guide, independent identity and reviewed local data tools (source only)

- Add a three-page Hebrew/English first-use guide and a reusable Settings entry. Capture actual foreground native ownership; separate Later/Complete durable decisions with failed-commit rollback.
- Add a Cabessa C launcher mark with adaptive and monochrome variants. Assign application and every launcher alias explicit Cabessa icons; verify compiled references and emitted geometry.
- Export only the current account's Feed/Story hide choices in a strict versioned JSON schema. Bound input to 2 MiB and 10,000 rules per channel; reject unknown, duplicate, malformed or noncanonical data.
- Review the union of previous and incoming account IDs, including restored visibility, renames and differing channel labels. Replace both maps only after explicit confirmation and exact account/session/baseline checks; preserve rollback and quarantine.
- Add voluntary local diagnostic previews and saves with an allowlist of version, storage states and counts. Exclude personal identifiers, credentials, content, URLs and raw logs; no automatic upload.
- Handle file picking/results in one non-exported Activity with an in-memory one-use handoff. Bind clicks to their current page, revoke stale sessions/results, keep provider I/O bounded and off-main, and disclose partial saves after interruption.
- Add source regressions, manifest/branding gates and synthetic Android guide/document/UI scenarios. All 159 source + 55 gate tests passed locally and in CI; 74 Java + 27 Kotlin files compiled. All 22 default patches, five same-output DEX checks and compiled application/16-alias branding passed on the exact original base.
- Android CI passed 23 framework cases and 146 UI renders (149 named captures including three player images). Review corrected Hebrew/Latin handle direction and guide paragraph alignment; actual-layout checks cover the bidi correction and large-text note reachability.
- Preserve resource-encoder and Activity startup failures, their fixes and successful checkpoints in the [publication evidence](release/0.1.9-PUBLICATION.md). No new signed APK.
- Android versionCode 386214581. Signed beta and live owner-device acceptance remain separate; latest signed APK is 0.1.6.

## 0.1.8.4: compact content controls and owned secondary dialogs (source only)

- Put search, Following/Hidden tabs and account choices before optional content explanations; keep partial/error/storage/filter notices visible outside the collapsed options panel. Preserve all three Feed/Story/Both controls,48dp targets and account-local persistence.
- Track More/Caption/Creator dialogs as player-owned windows; dismiss them on pause, destruction and playback-identity expiry. Reject old menu callbacks and defer Copy until the current player regains focus.
- Revoke an unconsumed native share/report launch when the player actually returns from pause. A late old host cannot act or cancel a new valid attempt.
- Require the exact original package/version, non-mount patching, the ordered PATCHING/REBUILDING stages and all22 default patches in a successful report. Reject unknown/duplicate patch names and failure metadata.
- Add a no-release-key original-input preflight and unsigned FULL/validate integration runner, with provenance and same-output bytecode checks. Integrated native entry verification requires both independent guard prologues in either reviewed safe order.
- Resolve two actual FULL fingerprint ambiguities using original method/resource contracts. Rebind internal labels at four injection sites after emitted checks exposed six wrong branch continuations; preserve both native viewer guards and original non-Reel paths.
- Require 39 implemented native loader/social/comment bridges and their reviewed native member definitions, callback/presence hooks and meaningful branch targets. Reject unfilled stubs and aligned-but-wrong continuations.
- Export one hashed private synthetic-app evidence snapshot with bounded transport retries and staged extraction. A truncated archive or failed instrumentation remains a failed verification.
- Add real Android secondary-dialog disposal, stale callback, valid Copy and identity-loss cases; extend content UI verification to tabs/search/options and the collapsed active-filter notice. Source version0.1.8.4 and future Android versionCode386214580; no signed release APK.

## 0.1.8.3 — feed reliability, owned playback and native navigation (source only)

- Fix the native own-following factory argument order: null search query, original module context, exact owner path and cursor. Require explicit successful users/has_more metadata before complete state.
- Bound response/page/account sizes, stop repeated no-progress pages, preserve last-good continuation, and retain hard-limit state until an explicit refresh.
- Cancel directory work on pause/stop/close; reject old callbacks and replacement sessions even for the same numeric owner. Resume never starts a new fetch automatically.
- Recheck saved hide/viewed policies on decoded eager/cold cache lists and inside both inspected main-feed delivery loops. Skip hidden candidates using the native iterator/rejected-ID continuation.
- Preserve feed cursor/status/nested data after filtering, including empty pages. Missing request ownership no longer bypasses the timeline filter.
- Roll back failed viewed-history commits that changed memory; use confirmed policy and disable edits after an unverified rollback. Reject conflicting author ID fields.
- Require attached window-token ownership and exact native session for local feed actions and deferred native options; replace an older open local sheet with a new valid selection.
- Require a live owner-bound selected-Reel handoff before lookup, URL access, preparation and playback. Reject same-owner session replacement, stale Intents, queued stop-after-resume callbacks and process restoration without live authority.
- Block four common native Clips viewer/prefetch entries and a separately discovered Reel URL fragment launcher. No generic URL interception or unsupported automatic conversion to single-Reel playback.
- Add release gates for the three native patches, implementation classes and compiled application debug/test flags; versionCode 386214579.
- Replace the active historical privacy text with a current local-data audit; inspect existing backup/extraction/TLS resources without rewriting native authentication or trust configuration.
- Pass ten actual Android playback/identity cases and 60 UI renders on API 35/KVM with synthetic accounts and media. Verify all nine saved choice states; require three visible first-account controls and checked-indicator pixels in the exact accepted scrolled screenshot. Preserve initial environment failures separately.
- Local and CI source/release verification: 109 + 15 tests passed, 67 Java and 26 Kotlin sources compiled; the downloaded CI bundle is byte-identical to the local build. Three separate unsigned native diagnostics are static evidence, not full original-base or live-account validation. No signed release APK.


## 0.1.8.2 — isolated Reel comment and native sheet actions (source only)

- Compose text comments and replies to a proven root comment inside the isolated player; retain the exact in-memory draft across configuration changes.
- Use real native creation/idempotence fields and observed edit metrics; require response identity/acknowledgement, block ambiguous reposts, and reconcile only from fresh matching server proof.
- Read both native reply cursor directions; distinguish omitted parser fields from an explicitly exhausted page.
- Like/unlike proven comment IDs, with unknown state after an ambiguous mutation and fresh-read recovery.
- Reject conflicting comment identities before page insertion, bound unique records across all threads, preserve reply-author identity across refresh, and separate server success from local display capacity.
- Open the native Direct recipient picker for the selected Reel and the native report-reason flow through a one-use, non-exported host; guard inspected native Clips-viewer entries and keep playback paused on return.
- Add a read-only creator card. Full profile navigation, child-to-child reply semantics, attachments and comment editing/deletion remain outside this milestone.
- Keep canonical URL sharing separately labelled in the menu. No live Instagram mutations were performed during verification.
- Android versionCode 386214578. Java/Kotlin compilation and separate new-patch DEX diagnostics passed; full original-base integration and on-device acceptance remain required. No signed release APK.

## Unreleased: per-account Feed and Story controls

- Rename the existing management screen and entry points to Manage my content / ניהול התוכן שלי.
- Add separate Feed and Story checkboxes plus a derived Both checkbox; a combined change commits both maps atomically.
- Preserve account-scoped feed selections as feed only, stable author identity, hidden-list union, search and per-channel counts.
- Detect failed Android commits that already changed memory; roll back both maps or mark that owner unavailable until process restart.
- Filter exact Story delivery responses with request-owner isolation and guard cached native Story/highlight item access, including indexed placeholder paths.
- Require the native Story exclusion patch in future release gates. Full signed/device acceptance remains deferred; no signed release APK.

## 0.1.8.1 — isolated Reel chrome and social actions (source only)

- Edge-to-edge video, overlay controls, caption and author, progress, link share/copy and mute.
- Native request builders for like/unlike, save/unsave, and text comments with explicit next-page loading.
- Account/selected-media binding, one request at a time, server acknowledgement, no optimistic success or automatic mutation retries.
- Recycled comment list, foreground checks, interruption cleanup, recreation without extra media.
- Android versionCode 386214577. No signed or distributable APK.
- Live-account behavior, native patch application, comment composition/replies, native Direct share and additional options remain unfinished.

## 0.1.8 — source development, no APK

- Offer individual local hide and viewed/unviewed actions from the inspected main-feed overflow click. Original Instagram options remain accessible.
- Store manual viewed marks and optional filtering per account; network delivery is not viewing.
- Add isolated player mute/unmute, creator attribution, tap-to-pause/play and canonical link sharing (no CDN URL).
- Maintain source-stop barrier, no next-video navigation and no automatic updater.
- Android versionCode 386214576. 31/31 source and release-gate tests passed; 49 Java and 20 Kotlin sources compiled.
- Native patch application, authenticated device behavior and a signed APK remain pending.

## 0.1.7 — source development, no APK

- Native paginated own-following directory, local search and individual hide/restore.
- Account-scoped selections and request-owner snapshot, no automatic legacy import.
- Increment Android versionCode to 386214575; stock base unchanged.
- Source verification only. Full patch application, signed APK and authenticated acceptance pending.

## 0.1.6 — consistent controls and isolated Story playback

- Use one restrained light/dark control system for Home, settings, hidden accounts and the shared-video player. Preserve Hebrew RTL, 48dp targets and large-text layouts.
- Replace the fullscreen video dialog with a non-exported opaque Activity; keep the source Story paused during lookup and playback.
- Wait until the original Activity has completed stopping before preparing a decoder. Require foreground ownership and a new Play tap after returning from background or recreation.
- Release media resources, cancel lookup and revoke the selected-request capability on cancellation or backgrounding.
- Add behavioral lifecycle regressions, compiled-APK manifest/class gates and an Android framework harness using synthetic media. The harness does not validate Instagram account behavior.
- Signed APK produced with the original release certificate. 29 source/release tests, eight Android framework scenarios and 48 UI renders passed. Authenticated Instagram phone acceptance remains pending; see [the publication report](release/0.1.6-PUBLICATION.md).

## 0.1.5 — persistent local feed exclusions

- Add a home and settings entry for hiding and restoring feed authors.
- Store explicit exclusions in private Android preferences; observe up to 200 recent authors in process memory.
- Prefer stable author IDs, upgrade manual handles on observation, and preserve native feed cursors and order.
- Restrict filtering to successful timeline responses; keep profiles, stories, messages and login unchanged.
- Signed APK produced on 2026-11-26; real-device acceptance remained pending.

## 0.1.4 — shared Reel from Stories (source preview)

- Intercept the organic CLIPS story reshare sticker before opening the native Reel pager.
- Reuse the isolated player and native authenticated one-media fetch. Match native primary/fallback identifier precedence; reject missing or malformed IDs.
- Retain DM playback, Following feed and all restrictions; generalize shared-player copy.
- Java loader regression cases and static inspection of the existing APK pass. Kotlin compilation, patch application, signing and device testing remain pending.

## 0.1.3 — single shared Reel and continuous Following feed

- Builds the previous Following-pagination source work into an installable update.
- Adds final timeline-parameter enforcement so later native map merges cannot restore ranked feed.
- Labels the combined-home shortcut “Friends’ posts · newest first”.
- Intercepts Direct Reel selections and resolves only the selected media through native authenticated transport.
- Adds a fullscreen single-video player with pause, replay, seek, close, grayscale, cancellation and resource cleanup.
- Keeps general Reel navigation and media getters guarded; a per-request ID/module capability permits the selected fetch only.
- Preserves the existing package, signing certificate, working native login and default original signature-trust checks.
- Adds targeted gate, loader, URL-source and Following-parameter regression coverage. Device playback/chronology checks remain pending.

## 0.1.2 — source preview (not built)

- Restore native continuation in the Following-only feed, while preserving ad and suggested-unit filtering and the existing Reel block.
- Retain the Friends’ posts shortcut from 0.1.1.
- Add regression checks for first and subsequent feed responses, preserving server-provided continuation.
- Shared-Reel playback is under design; the existing strict playback block remains unchanged.
- Full APK build and device acceptance are pending.

## 0.1.1 — source preview (not built)

- Added a Friends’ posts shortcut below the inbox stories tray.
- Opens the existing native Following-only destination.
- Retains the finite feed, original login flow and all fixed restrictions.
- Older posts outside the server-provided batch remain accessible through profiles; full feed-history pagination is not implemented.
- Android build and device validation are pending.

## 0.1.0-beta.1 — 2026-11-25

- First signed personal Android test build based on Instagram 456.0.0.53.78.
- Fixed content policy, stories/messages home, finite Following feed, grayscale.
- Removed external updater, Debug bridge, Ghost Mode and unlock timer.
- Signature-trust bypass not applied.
- Build verification completed; real-device and runtime-network testing pending.

The original upstream changelog is retained in [docs/upstream/FEURSTAGRAM_CHANGELOG.md](docs/upstream/FEURSTAGRAM_CHANGELOG.md).
