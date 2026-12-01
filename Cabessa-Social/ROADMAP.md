# Cabessa Social development roadmap

The last signed installation is 0.1.6. Intermediate milestones are source
development, not installable releases. The owner requested more critical quality
iterations before a new APK. No external updater or temporary unlock mode.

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
| 0.2.0 | Owner-only signed beta, only after preceding source milestones and exact-base patch application pass | Full install, live-account/device acceptance by owner |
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

0.1.9 implements the short first-use guide, independent launcher identity,
reviewed Feed/Story preference portability and voluntary local diagnostics.
The import confirms both the exact original session and the reviewed storage
baseline. The file UI and provider work have explicit lifecycle and resource
bounds. See [the implementation and next steps](docs/LOCAL_TOOLS_019.md) and
[the critical local-data review](docs/LOCAL_DATA_REVIEW_019.md).

The mandatory original-base route passed on final 0.1.9 source: all 22 default
patches, five same-output DEX gates, the non-exported local-data Activity and
compiled launcher branding. Local and CI suites passed 214 tests; Android passed
23 framework cases and 146 UI renders. The
[publication record](release/0.1.9-PUBLICATION.md) retains source hashes, actual
failures and reviewed captures. These remain distinct from native Instagram
and owner-device acceptance.

Next: prepare the owner-only 0.2.0 beta with the existing package/signing identity,
then complete real login/2FA, account switching, Story/audio handoff, native
share/report return paths, Following pagination, notifications, upload, external
document providers, traffic and update compatibility on the owner's device.
No signed release or completed live-account acceptance is implied by source
or synthetic Android verification. The remaining social-feature gaps above
stay explicit until their native contracts and safe routes are implemented.
