# Stability, account isolation and privacy audit

## Scope

This is the source audit accompanying 0.1.8.3, including the first concrete work
from the planned 0.1.8.4 stability/privacy stage. It does not close the later
owner-device acceptance stage. The last signed installable version remains
0.1.6; no release key or live Instagram account was used for this milestone.

The inspected APK is the owner's existing Cabessa Social 0.1.6, based on
Instagram 456.0.0.53.78. Its SHA-256 is
`8853331a7899bd84eb3ad28e3b89379ee283f6706d34aa269055b45c8ece7752`.
The full integrated patch set still needs the exact supported original base;
applying a new patch separately to an already-modified clone is static diagnostic
work, not a full integration test.

## Findings addressed in this iteration

| Risk found in the source/native contract | Change and evidence | Remaining boundary |
| --- | --- | --- |
| Following module was sent as a search query | Correct native argument order; explicit raw users/has_more/status; emitted DEX verification | Live directory contents and rate/error responses |
| Missing metadata looked like an empty complete directory | Nullable raw accessors; atomic pages; immutable last-good cursor on error | Service-specific responses not captured in development |
| No-progress or hard-limit pagination could continue misleadingly | Five non-progress pages stop loading; hard bound survives later errors until refresh | Very large real accounts and native UI retry experience |
| Missing captured request owner bypassed the feed filter | A timeline still creates its filter with unknown owner; recognized posts withheld, unrelated payload and cursor bytes retained | All uninspected request transports and response shapes |
| Cached posts bypassed current hide/viewed rules | Decoded eager/cold lists and optimized/lazy selection loops recheck owner-local policy | Already-mounted Views are not forcibly rebound; other proprietary cache paths |
| Failed commits could leave changed in-memory preferences | Rollback or quarantine with confirmed policy; no false saved state | OS/storage faults beyond commit results |
| Same numeric owner could conceal a new session | Exact native session object checks at lookup, menu action, handoff and playback boundaries | Authenticated account switches on the final APK |
| Detached Views or a last-resumed Activity could open an account action | Actual attached window token required for sensitive feed actions | All proprietary screen lifecycles |
| A restored URL or old callback could revive playback | A live owner-bound handoff is required; stale callbacks revoked; URL alone never authorizes a decoder | Real process death/recovery and task behavior on an owner device |
| Cached native navigation could open a Reel pager shell | Five inspected Reel-specific entry guards before native viewer creation | Complete notifications/deep-link inventory and device handling |
| A future test/debug artifact could enter release validation | Compiled application manifest rejects debuggable, testOnly and unknown/resource-valued release flags | Final signed artifact must actually run the release pipeline |
| Historical privacy text described removed product options | Current local-data and network documents replace the active text; upstream text moved to history | Native traffic measurement and vendor backup tests |

Detailed evidence: [Following](FOLLOWING_RELIABILITY_0183.md),
[feed cache](FEED_CACHE_0183.md), [navigation](reel-entry-audit-0.1.8.3.md),
[privacy](PRIVACY.md), [network policy](NETWORK_POLICY.md).

## Read-only native manifest/resource audit

The decoded manifest references were resolved through the APK resource table,
then the referenced XML resources were decoded with the pinned SDK aapt2.
[The audit receipt](NATIVE_SECURITY_AUDIT_0183.json) records the input and decoded
output hashes. No native login, backup or trust configuration was rewritten.

| Area | Observed in the inspected APK | Interpretation |
| --- | --- | --- |
| Debug/test flags | `debuggable=false`, `testOnly=false` | Consistent with a production application; new release gate also rejects unsafe final values |
| App backup switch | `allowBackup=true` | Do not describe this app as having backup globally disabled |
| Legacy backup rules | `xml/backup_rules`, compiled `res/7tm.xml`; includes only sharedpref `autobackupprefs`, requires client-side encryption; file/database/external root exclusions | Cabessa preference names are absent from the allowlist; this is not a vendor-restore test |
| New extraction rules | `res/7tn.xml`; cloud backup requires encryption capability; cloud/device-transfer lists include only native `autobackupprefs` | Must be checked again on the final integrated APK and actual OS/vendor |
| Network security | `res/7tq.xml`; base cleartext true, service-domain rules false, selected link-shim exceptions true; system trust anchors and native pins | Mixed native policy is preserved; no claim that all client traffic is HTTPS or covered by the extension |
| Player export | Existing opaque, non-exported player architecture retained | A private in-memory capability is also required; manifest export alone is not authorization |
| Login/challenge/post handlers | Inspected native method bodies preserved in the navigation diagnostic | Static equality is narrower than functional login/2FA acceptance |

## Resource and lifecycle decisions

Following loads are sequential, bounded and explicitly initiated; resume never
starts them automatically. Cache policy lookups use bounded owner-local caches.
No automatic mark-as-viewed is inferred from network delivery or a cache read.

The selected player's original Activity must stop before metadata lookup and
decoder preparation. Returning from another screen or recreating the player
requires explicit playback. Identity loss clears media/metadata/social routes
and fails closed. A live same-process handoff can preserve position during player
recreation; destruction/replacement of its source cannot be treated as permission
for a restored URL.

## Synthetic Android verification

The final API 35/KVM run passed ten playback/identity cases and 60 UI renders
using real production Activities and MediaPlayer with synthetic source/session
and local-media bridges. It checks stale Intents, same-owner session replacement,
source stopping before lookup/decoder creation, late preparation, recreation,
Back and explicit resume. All 66 recorded production-source hashes match the
final checkout. It does not test live Instagram login, social acknowledgements
or the native Story controller. See the [framework report](ANDROID_FRAMEWORK_0183.md)
and [runtime receipt](../release/0.1.8.3/android-verification.json).

The visual audit also found a capture-timing weakness. The harness now verifies
the first checked indicator's actual screenshot pixels after its geometry/frame
checks and saves that same accepted bitmap; all prior behavioral assertions stay.
All twelve final scrolled choice images were visually reviewed. A remaining UX
improvement is to shorten the introductory content on narrow, large-text screens.

## What is still required

1. Apply the complete dependency set to the supported original base and inspect
   the integrated DEX/manifest, then exercise ART without missing bridges.
2. Validate real login and 2FA, switching accounts, logout/login to the same
   account, notifications and external post/Reel links on the owner's device.
3. Exercise cold/prewarmed feed caches, an entirely hidden page, continued older
   pages, and a real Story with audio during the transition to the isolated player.
4. Review the comment keyboard, large-text/RTL layout, native Direct recipient
   picker and reporting flow using the final app. The synthetic framework app
   cannot establish authenticated server acknowledgement.
5. Check backup/restore and traffic on representative OS/vendor versions, and
   recheck package/version/signing identity when preparing the deferred 0.2.0 beta.

The next source stage is the remaining 0.1.8.4 audit and integration preparation.
The planned 0.1.9 onboarding, preference portability and redacted diagnostics are
not implemented by this iteration. A signed 0.2.0 beta remains deferred until its
prerequisite gates and owner acceptance are satisfied.
