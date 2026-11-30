# Cabessa Social development roadmap

The last signed installation remains 0.1.6. Intermediate versions are source
milestones, not installable APK releases. Preserve the signing identity; create
the next signed APK at the 0.2.0 closed-beta gate for the owner's own acceptance
testing, before 1.0.0. No automatic updater.

| Version | Scope | Gate |
| --- | --- | --- |
| 0.1.7 | Stability and complete Following directory; isolated account preferences; monotonic versionCode | Source checks; authenticated acceptance deferred |
| 0.1.8 | Individual local feed actions, manual viewed marks, optional filter, player mute/attribution/link sharing | Source tests and compilation passed; native acceptance pending; no release APK |
| 0.1.9 | Onboarding, independent branding, voluntary diagnostics, preference export/import | Source tests; no release APK |
| 0.2.0 | Owner-only signed beta, then limited pilot subject to distribution review | Actual device acceptance |
| 1.0.0 | Stable release | Fix pilot findings, security/privacy and distribution review |

Real login/2FA, push, deep links, upload and media routes, account switching,
actual Following enumeration and chronological pagination, traffic, and
coexistence with the official app remain mandatory acceptance cases. No source
test or signed file alone establishes these behaviors.
