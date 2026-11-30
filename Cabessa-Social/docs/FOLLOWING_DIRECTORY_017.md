# 0.1.7 — native following directory (source development)

The old screen exposed at most 200 recently observed timeline authors. It is
replaced by an explicit load of the signed-in user's native following list.
The native route in the inspected 0.1.6 APK is
SubscriptionManagementRepository.B6y → LX/0Xbk;.A00 → LX/0Xbk;.A05
(friendships/%s/following/, max_id). The native parser returns LX/0HNp;
getItems and D1c; User A7M and A8L supply stable ID and username.
The bridge uses IgFragmentActivity.A1v and UserSession.getUserId/hasEnded,
the existing native request scheduler and callback, not a credential reader,
cookie store, external resolver or private HTTP implementation.

Only an explicit button initiates loading. Pages are sequential, with 850ms
spacing, one in flight, a 20-second timeout, cancellation on dismissal/pause,
no automatic retry on failure, opaque cursors, duplicate-ID handling, and
repeat-cursor detection. Limits (10000 accounts/1000 pages) prevent runaway
requests. A limit, error, missing native account, or premature cancellation
is labeled partial, not complete. Complete means the service returned no
next cursor; it is not an independently verified count against the account.
Search filters all loaded names; rendering is paged in sets of 50. Refresh explicitly resets the directory, not the saved selections. No new
follow, unfollow, native mute, bulk hide or account modification is made.
Only individually selected directory entries can be hidden; hidden entries
can be restored even if they no longer follow. Legacy selections are retained
as read-only history and not automatically copied across accounts. Known stable
legacy IDs are indicated on matching rows so the user can reselect individually. Name-only legacy matches are labeled as unverified.

The response filter snapshots the owner at native Tigon dispatch from the
request-specific authentication object LX/03qk;.A04 → LX/03nv;.A01 →
LX/03fe;.A02 (the native IG-U-DS-USER-ID getter). No authentication token is
read. Missing or unrecognized ownership leaves the native timeline unchanged;
it never uses a different active account's settings. An auth identity that changes on a reused request is considered ambiguous. A failed preference read cannot overwrite existing selections. The owner-specific local
selection set is snapshotted per response. Native cached content can still
require refresh; oversized/unknown timeline items retain the prior conservative
pass-through behavior. The native request owner path and actual Following
pagination need real-account validation with the final APK.

Android versionCode is 386214575, one above the shipped 0.1.6 build. The
stock Instagram versionName/wire version and Cabessa signing identity are
unchanged. A new release APK is intentionally not produced at this stage.

## Verification scope
New pure Java directory and scope tests use synthetic data including 7500
accounts, pagination, repeated cursors, empty pages, stale responses, duplicate
IDs and account isolation. Compilation checks Java and Kotlin only; it is
not proof of native bridge execution. Full patch application and authenticated
login/2FA, push, deep links, network privacy, cached/empty pages, account
switches and this directory must be tested before distribution.
