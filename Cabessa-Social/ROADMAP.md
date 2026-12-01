# Cabessa Social development roadmap

The current signed owner beta is **0.2.0-beta.1**. The source milestones since
0.1.6 are now included in an installable owner update. Live account and device
acceptance are still open. No external updater or temporary unlock mode.

| Version | Scope | Gate |
| --- | --- | --- |
| 0.1.7 | Complete native Following directory and account-isolated selections | Source tests passed; native acceptance open |
| 0.1.8 | Individual feed actions, manual viewed marks, isolated player controls | Source tests passed; native acceptance open |
| 0.1.8.1 | Reels-style overlay, native like/unlike, save/unsave and text comment reading | Source verification; native application and actual server acceptance open |
| Before the next release | Manage my content: per-account Feed / Story / Both selections, account-safe network filtering and cached native Story guards | Source and isolated-patch verification; exact-base integration and device acceptance open |
| 0.1.8.2 | Text comment creation, replies to root comments, comment likes, dual reply pagination, native Direct share/report sheets and a read-only creator card | Source implementation and separate native-patch diagnostics passed; full original-base integration, keyboard/UI and live-account acceptance open |
| 0.1.8.3 | Feed reliability and navigation: all-following pagination/account switch, empty filtered pages, cached content, post/deep-link entry points | Source/JVM gates, ten synthetic Android cases, 60 UI renders and separate native diagnostics passed; exact-base/device acceptance remains open |
| 0.1.8.4 | Stability/security/privacy audit: login/2FA, notification paths, storage, lifecycle, resource limits, network and update identity | 165 source/gate tests, all 22-patch original integration and five DEX verifiers, 14 synthetic Android cases and 72 UI renders passed; native account/device acceptance remains |
| 0.1.9 | Onboarding, independent launcher branding, voluntary redacted diagnostics, reviewed account-bound content backups | 214 source/gate tests, 22-patch integration, five same-output DEX checks and branding passed; 23 synthetic Android cases and 146 UI renders passed with visual review; native acceptance remains |
| 0.2.0-beta.1 | Signed owner beta with scoped automatic permission-offer suppression and all preceding source milestones | 253 source/gate tests, 23-patch integration, six signed-output DEX gates and 23 synthetic Android cases passed; owner installation/live acceptance open |
| 1.0.0 | Stable release after owner/pilot defects and distribution review | Actual device evidence, safety/privacy and distribution rights |

The 0.1.8.2 milestone does not mean every Instagram social feature is complete.
Child-to-child reply/mention semantics, attachments, comment editing/deletion,
and safe full-profile navigation remain unimplemented. They need explicit
native-contract work and a scoped route before being offered in the player.
See [the milestone audit](docs/REEL_SOCIAL_0182.md) for verified behavior and limits.

The isolated viewer must only operate on the explicitly selected Reel.
A feature is not complete if it opens the native pageable viewer, audio/
hashtag recommendation feed, silently enables a blocked surface, displays fake
success, or works only with test doubles. Never create buttons without an
implemented route. Native profile/navigation and comments must not allow a
path back into unrestricted Reel scrolling. The signed beta is not guaranteed
ready merely because compilation passes. Live login, 2FA, account switching,
notifications, links, upload, media, real pagination, traffic and update
compatibility are mandatory acceptance cases. Before sharing the modified
proprietary APK, review the distribution rights and account risks.

## Completed now and next steps

The owner beta is signed with the existing certificate and a higher versionCode.
It suppresses the identified recurring contact offer, five standalone permission
onboarding nodes and the automatic FriendMap offer/fallback blocks. Mixed quick
screens include notifications and remain unchanged; the exact screen reported
by the owner still needs identification if it recurs.

The [publication record](release/0.2.0-beta.1-PUBLICATION.md) records the final
source, all-patch integration, same-signed-output checks, CI evidence and two
actual stopped attempts. The [permission review](docs/PERMISSION_REVIEW_020.md)
keeps the scope and mixed-screen limitation explicit.

Next: install over the existing app without clearing data and complete the
[owner checklist](docs/OWNER_BETA_020.md). Prioritize recurring prompts, real
Story/audio handoff, selected-Reel actions and native-sheet return, Feed/Story
persistence, notifications and normal uploads. Login/2FA, account switching,
external document providers, traffic and update compatibility remain live checks.
The remaining social-feature gaps above stay open until their native contracts
and safe routes are implemented and verified.
