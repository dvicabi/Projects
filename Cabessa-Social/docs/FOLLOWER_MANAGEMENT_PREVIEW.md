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
- Individual direct friendship-status verification, direct one-tap unfollow, historical
  changes are not implemented by this preview.

The base APK, launcher icon, home/navigation, feed, player, privacy settings and main branch
are not replaced. No APK is produced by this source commit.

## Local review exclusions
Users can mark followed accounts as always keep following. Stable IDs and the last selected username are stored in private app preferences scoped to the authenticated owner. The default nonreciprocal review hides these rows; a toggle reveals them, without altering true totals or relationship labels. The separate protected list can remove old exclusions even when the user no longer appears in either scanned directory. No actual follow or unfollow is performed. A failed/corrupt preference read disables review actions rather than silently treating protected accounts as unprotected. Failed writes roll back; an uncertain rollback disables the affected owner's store until restart.

The previous CI run passed 254 source/tool tests and Android compilation but failed the old following-only emitted-DEX verifier. The verifier has been updated to validate both exact routes, modules, cursor guards, native anchors and denial branches. The new CI run remains the release gate; do not treat the updated source as verified Android behavior until it passes.
