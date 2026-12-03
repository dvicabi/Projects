# Follower management — source preview

Base: the owner-preferred signed 0.2.0-beta.1 source, commit b59a2d2947730c2be489aa6ae2d8382ee03820d0.

Entry: own profile → Cabessa preferences → Content → Manage followers.
The screen starts no requests until the user initiates a scan. It loads the owner's following
directory and then the owner's followers directory, reusing the existing authenticated session,
native request serializer, cancellation, page limits and explicit exhaustion checks.
No credentials or session tokens are copied, no external service, no new permissions, no
disk history (only explicit local protection choices are stored), no background retries and no automated account mutations.

The comparison is by stable numeric account ID rather than username. Neither list is classified
until both directories report explicit successful completion. Missing pages, failure, account
change and cancellation invalidate results. Results are snapshots rather than a live status.
The chosen row can be rechecked by a new complete scan or opened through a package-scoped
native Instagram profile deep link. The existing native profile's own follow/unfollow control
is used manually; there is no direct unfollow request. Verify the actual account in the native
profile before changing a relationship. The selected username is checked against the completed
snapshot before opening. An old snapshot requires refreshing.

Native inspection of the existing beta.1 APK found LX/0INI;->B6y with the exact
friendships/%s/followers/ and reel_viewer_settings_page anchors, calling LX/0Xbk;->A04,
which delegates to the same A05 serializer used by the existing A00 following bridge.
The preview extends the same explicitly owner-limited, cursor-capable A00 bridge.
The patch now checks the follower route and factory before building.
These are static findings, not a successful authenticated server request.

## Release gates (not yet satisfied)
- Compile Java extension and Kotlin patch bundle.
- Verify the native response contract and pagination against the frozen original base.
- Test the followers endpoint on a signed-in test account, including empty/private/large
  lists, repeated cursors, permission/rate-limit errors, account switching, and changed
  relationships during a scan. Compare complete counts with Instagram's native lists.
- Test the package-scoped profile deep link and manually confirm follow/unfollow UI.
- Android visual testing in Hebrew and English, light/dark, narrow screens.
- Run source/integration tests; sign a new APK using the existing owner key only after gates.
- Direct one-tap unfollow is not implemented. The new status/history source requires the gates below.

The base APK, launcher icon, home/navigation, feed, player, privacy settings and main branch
are not replaced. No APK is produced by this source commit.

## Local review exclusions
Users can mark followed accounts as always keep following. Stable IDs and the last selected username are stored in private app preferences scoped to the authenticated owner. The default nonreciprocal review hides these rows; a toggle reveals them, without altering true totals or relationship labels. The separate protected list can remove old exclusions even when the user no longer appears in either scanned directory. No actual follow or unfollow is performed. A failed/corrupt preference read disables review actions rather than silently treating protected accounts as unprotected. Failed writes roll back; an uncertain rollback disables the affected owner's store until restart.

The previous CI run passed 254 source/tool tests and Android compilation but failed the old following-only emitted-DEX verifier. The verifier has been updated to validate both exact routes, modules, cursor guards, native anchors and denial branches. The new CI run remains the release gate; do not treat the updated source as verified Android behavior until it passes.

## Direct status, verified profile navigation, history and performance (next preview)
The frozen beta.1 APK contains a single-target native profile relationship request and dedicated parser. This source adds an explicitly initiated one-target request, reusing the authenticated native session with an owner/target guard, cancellation, a 15 second timeout and no retries. A parser hook observes actual Boolean JSON tokens for both directions, rather than trusting a primitive false default. The response must be acknowledged and both tokens must be present exactly once on the exact response object. Temporary evidence is bounded, weak, and discarded on completion or cancellation. The emitted DEX verifier now checks the direct factory, guards, callback, parser hook, and native status contract. A missing, malformed, duplicate or stale response is unknown, never a negative result.

The UI distinguishes list snapshots from a direct check. An explicitly verified nonreciprocal target has a shortcut to the existing Instagram profile, where the owner can manually unfollow. Native inspection of the frozen ViewProfileUrlHandler confirms the numeric id and id_type=igid route; no username-only mutation route, no automated account changes. Real Android navigation and server behavior still require a signed-in device test. No direct unfollow request is implemented.

History is opt-in per save: only the last two explicitly saved complete follower scans are retained in app-private preferences for the authenticated owner. Compare new and missing IDs, search and clear history locally; no missing ID is labelled as a confirmed unfollow. Rechecks do not replace history. Disk work is off the UI thread. Failed or corrupt writes do not silently replace old history. Each completed comparison builds a sorted category index once. Directory pagination validates a bounded page delta before merging rather than copying the entire accumulated directory per page. Existing directory tests and new history/index/status tests cover these paths. The previous commit e0fa123 passed 257 source/tool tests and original-base integration; the new code awaits its own CI and signed-in runtime validation.

## Individually confirmed unfollow (new source preview)
The frozen APK contains a native user action factory LX/0Ghy;->A01 with an explicit action argument and the native UserActionUnfollow enum. The new bridge fixes the action to that enum and one numeric target; it does not build arbitrary action routes or read credentials. Before dispatch, the UI requires an explicit target-specific confirmation and a fresh native relationship read, then rechecks owner, session and protected choices. It sends at most one write and performs a single independent readback. Only an explicitly verified current non-following status removes the row from the review view. The scanned counts remain snapshots and the number verified after the scan is displayed separately. Failed or ambiguous writes are not retried, and server friction/status is not treated as success. Actual account effects, native cache refresh, and usability must still be tested on an authenticated Android device. The last fully verified integration commit is 0f2119c (263 source/tool tests). New write code awaits its own CI and runtime gates.

## Compact review screen and Android framework validation
The review keeps scan, search, category and account actions prominent. Secondary exclusion/history tools are collapsed by default. The scan timestamp and account-specific accessible action labels make stale snapshots and targets clearer. The confirmation dialog is tracked and dismissed when the account or screen becomes unavailable; duplicate confirmation windows are blocked. The separate smoke APK replaces only native placeholder bridges with a deterministic in-memory fixture. It exercises two directory pages, withholding incomplete results, protected filtering, search, verification, cancellation of the first confirmation, fresh pre-write check, one mock write and independent readback before removing the row. The existing framework runner now requires these transactions in English, Hebrew, Hebrew system locale, light and dark themes, including narrow large-font rendering. Screenshots are collected from Android, not generated mockups. These synthetic results cannot establish behavior of a real Instagram server or native cache refresh. Commit 6bcc1f2 passed 268 source/tool tests and original-base integration before this UI/test update. No owner APK is signed or distributed by this workflow.
