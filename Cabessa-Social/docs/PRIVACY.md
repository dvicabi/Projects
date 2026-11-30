# Cabessa Social privacy and local data

This describes the 0.1.8.3 development source. The last signed installation is
0.1.6. Source inspection and synthetic tests do not establish the behavior of
all proprietary Instagram code or a live signed-in account.

## Data added by Cabessa Social

| Data | Location and purpose | Lifetime / limits |
| --- | --- | --- |
| Feed and Story exclusions | Private Android preferences `cabessa_feed_exclusions_v2`; numeric signed-in owner ID, selected author IDs and displayed usernames | Kept on this phone across restarts; separate feed and Story keys; up to 10,000 choices per channel and owner |
| Manually viewed posts | Private preferences `cabessa_viewed_posts_v1`; owner ID, canonical post/author IDs and the optional hide-marked flag | Only an explicit local mark writes history; loading or scrolling does not mark a post; up to 10,000 marks per owner |
| Display preference | Private preferences `instagram_social_display` | Grayscale choice; content restrictions cannot be relaxed by preferences |
| Legacy selections | The earlier `cabessa_feed_exclusions_v1` store | Preserved for reference; no silent import into the currently signed-in account |
| Following directory | Screen-owned process memory | Up to 10,000 accounts, 1,000 pages and 500 accounts per response; loading stops on pause/close, timeout, invalid metadata or repeated lack of progress |
| Delivery evidence / lookup policy | Bounded process memory | Main-feed ledger up to 6,000 keys; hot preference policies up to eight owners per cache; no viewing event or remote mutation |
| Selected Reel, comments and draft | Player/controller process state | Bound to the exact native session and selected media; draft is retained for same-process configuration changes and cleared when the controller closes |
| Selected request permission | Process memory | One media ID, a fresh module, live owner/session predicate, maximum 30 seconds and four pending grants; revoked on cancellation or identity loss |

Sources: [content preferences](../extensions/extension/src/main/java/com/feurstagram/extension/ScopedContentMutes.java),
[manual marks](../extensions/extension/src/main/java/com/feurstagram/extension/FeedPostState.java),
[directory](../extensions/extension/src/main/java/com/feurstagram/extension/FollowingDirectory.java),
[request gate](../extensions/extension/src/main/java/com/feurstagram/extension/SharedReelRequestGate.java).

A failed write is not reported as saved. If Android changed memory before a
failed commit, the code attempts to restore the confirmed prior state. If that
rollback also cannot be verified, changes for that owner are disabled until a
process restart. Feed filtering uses the confirmed baseline. Unknown feed
storage denies recognized feed items instead of treating missing data as an
empty exclusion list. This does not guarantee durability across hardware or OS
failures beyond Android's commit result.

The isolated player currently carries a validated CDN URL in its private
Activity Intent for same-process recreation. It never shares that URL through
the copy/share controls. A restored Intent or saved playback position alone
cannot authorize playback after the live handoff has expired or the process has
been lost. This is an authorization protection, not a claim that Android never
retains Activity/task metadata. The player is non-exported.

## Account authentication and user actions

Instagram's existing account and session machinery remains responsible for login,
2FA and native account storage. The added code refers to native session objects
in memory; it does not add a password form, proxy, credential database or an
application-owned account backend. Exact session object identity is checked in
addition to the numeric account ID, so signing back into the same account cannot
reuse an earlier player's permission.

Likes, saves, comments, reporting and Direct sharing use the signed-in account's
native operations. They require user actions and acknowledgement where exposed
by the reviewed contract. They are real Instagram actions, not local decoration.
No such actions were sent to a live account during development validation.
Read receipts, typing and Story-view reporting keep their native behavior;
there is no Ghost Mode in this product.

## Network and diagnostics

The extension has no newly added analytics collector or remote diagnostics
upload. Known Instagram/Meta telemetry routes are blocked by the fixed policy.
This is not a claim that all Instagram telemetry is removed. Native transport,
CDN requests and uninspected paths remain part of the proprietary client.
See [the current network policy](NETWORK_POLICY.md) for the precise scope.

Source tests and diagnostic patch applications use synthetic data or a private
local APK. Their public receipts contain source/tool hashes, method contracts,
counts and pass/fail results. A release private key, APK signing password,
account token, cookie or authenticated response body is not part of those
receipts. There is no Debug interface, external updater or automatic traffic
capture in the added production code.

## Backup and network-security audit

The inspected signed 0.1.6 APK has `allowBackup=true`. Its referenced backup and
data-extraction XML include only the native `autobackupprefs` shared-preference
file; the added Cabessa preference file names are not included. The inspected
rules also exclude file/database/external data. This is a static observation of
that exact APK, not proof of every vendor backup implementation or a future APK.
No broad backup or TLS rewrite was introduced in 0.1.8.3.

The base network-security configuration is mixed: the default permits cleartext,
while declared service-domain configurations disallow it and selected link-shim
exceptions permit it. Native trust anchors/pinning are retained. The inspected
application is not debuggable or test-only. See the
[audit matrix](STABILITY_PRIVACY_AUDIT_0183.md) for evidence and pending tests.

## Remaining validation

An exact-base integrated build, real login/2FA, account switching, notification
and external-link routes, uploads, backup/restore and actual network traffic
still need owner-device acceptance before the signed beta. Those results cannot
be inferred from unit tests, static DEX inspection or the synthetic Android
player harness. Preference export/import and voluntary redacted diagnostics are
planned later and are not present now.

Historical upstream privacy text is retained separately in
[upstream/PRIVACY.md](upstream/PRIVACY.md); it is not the current Cabessa policy.
