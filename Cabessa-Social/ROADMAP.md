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
| 0.1.9 | Onboarding, independent branding, voluntary redacted diagnostics, preference export/import | No credentials in export; source checks |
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

0.1.8.4 simplifies the content screen while preserving Feed/Story/Both storage
and account ownership. Secondary player windows and pending native routes now
lose authority when their owning player or session changes. Source/release gates
reject partial success reports and require all 22 default patches. See
[the current audit](docs/STABILITY_0184.md) and
[the original integration route](docs/ORIGINAL_BASE_INTEGRATION_0184.md).

The exact original input was recovered and fully verified. All 22 default
patches passed FULL/validate application locally and in CI, with five same-output
DEX gates; the source snapshots and output hashes match. Fourteen synthetic
Android scenarios and 72 UI renders passed, including complete exports and
visual review. Receipts and actual negative controls are retained. Live login,
2FA, real Story/native-sheet Back paths, traffic and update compatibility remain
owner-device acceptance gates even after static integration succeeds.

Next: implement 0.1.9 onboarding and bounded preference portability/diagnostics.
Keep native device/account acceptance separate from those source milestones.
The signed 0.2.0 owner beta remains deferred. The remaining social-feature gaps
from 0.1.8.2 are still explicit; no unimplemented control is presented as working.
