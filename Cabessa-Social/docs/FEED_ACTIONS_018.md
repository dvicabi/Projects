# 0.1.8 — feed actions and isolated player

Source-only milestone. No new release APK. Last signed installation: 0.1.6.

## Native feed actions

Inspected existing 0.1.6 APK SHA-256
8853331a7899bd84eb3ad28e3b89379ee283f6706d34aa269055b45c8ece7752.

classes3.dex LX/00R1;.FSZ(View, Media, LX/0024;, int):void has six registers,
is public/final, and delegates to LX/0IaT;.FSZ. The corresponding
LX/00QE;.FSZ implementation calls LX/02Ye;.A02 to construct the post menu.
The same main-feed delegate contains the onClickUserName diagnostic marker.
Its public A00 field is a UserSession. The patch checks the exact signature,
register count, field and delegate call, then offers a local actions dialog.
The original method is cloned and remains accessible from the explicit
Instagram options action. This deliberately adds one tap for the original
options for recognized posts. No profile, Story or Direct menu is intentionally
intercepted.

Only a post identified in an owner-scoped Following timeline response can
get the local dialog. The 6000-entry in-memory ledger records delivery, not
viewing. Unknown, cached or ambiguous items retain the original native menu.
The post ID must agree with its numeric author ID. The account and post identity
are checked again before saving. Hiding changes one local author rule; it does
not unfollow, mute on the server, change a relationship or offer bulk hiding.
This uses the forced Following response, not independent verification of the
relationship for every post. The 0.1.7 full directory remains the other entry.

## Viewed marks

Manual only. Downloading/preloading/rendering a post is not a view event.
Marks are account-scoped and capped at 10000. Storage errors do not intentionally
overwrite existing data. The optional hide-marked filter is OFF by default;
it applies only to explicit marks on subsequent successful timeline responses,
retaining order and continuation cursors. To unmark a hidden post, show marked
posts again, refresh and use its local menu. Cached items can require refresh.
An all-filtered page may stop the native adapter; no repeated auto-fetch loop
or claim that all new content was exhausted is introduced.

## Isolated player

Verified against the existing APK: Media.A3T reads user, Media.A7M reads code,
and User.A7M/A8L return ID/username. The native bridges check accessors at patch
time. The player's share control appears only when the already selected media
has a valid shortcode. Its Android share intent carries a canonical
instagram.com/reel link, not a signed CDN URL, credentials or media bytes.
The recipient still needs access to private media. Sharing pauses playback.
Mute survives Activity recreation; the video surface can toggle play/pause.
Playback request state, rather than only the transient decoder flag, decides
whether a tap pauses. The existing exclusive foreground lifecycle gate remains.
No next item, autoplay queue, or like/comment controls without validated
native interactions.

## Source verification

- Verified source commit: 3b7d903e90d2c56ab8cf985e6da29c546c80d836.
- [CI 46503461313](https://github.com/dvicabi/Projects/actions/runs/46503461313):
  success; 20 behavior tests + 11 release gates; 49 Java and 20 Kotlin files;
  patch bundle compiled and loaded by Morphe CLI.
- The local tests cover explicit marks, account isolation, canonical key,
  conflicting IDs, stale/unknown deliveries, cursor preservation, storage
  failure, bounded ledger, and canonical link rejection.
- No native patch application, new installation APK, authenticated device
  test or visual/runtime Android tests of the new UI were performed.

## 0.2.0 acceptance

Verify the complete following list, account switching, current session
resolution, the main-feed native menu (including original option continuation),
individual local hiding, real timeline refresh and continuation through
empty pages, actual player sound/share/rotation/background behavior and
no duplicate Story audio. Check large fonts and both languages/themes.
The real login/2FA, push, deep links, posts and messages, traffic/privacy,
APK signature/update compatibility and distribution-rights checks remain.
