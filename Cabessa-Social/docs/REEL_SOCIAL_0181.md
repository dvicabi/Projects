# 0.1.8.1 — native-style isolated Reel player

Source milestone only; last signed APK 0.1.6. No release APK is created.

## UI and playback

One TextureView, overlaid header, right-hand social rail and bottom metadata
scrim. Portrait footage close to screen proportions fills the view; other
aspect ratios retain the full frame. The rail can scroll controls on a small
landscape display; it never scrolls video items. The comment sheet uses a
recycled ListView with explicit pagination, not a video pager.
The opaque Activity/source-stop barrier and one-selected-media delivery gate
remain in force. Comments, caption, sharing and more-options pause playback;
there is no next video, related feed or automatic resume after backgrounding.

## Native contracts inspected in the existing 0.1.6 APK

SHA-256:
8853331a7899bd84eb3ad28e3b89379ee283f6706d34aa269055b45c8ece7752

- classes2.dex LX/02pi;.A0R constructs LX/09xu; with like/unlike. A0L
  constructs media/%s/%s/ using the native parser/request infrastructure.
  The bridge constructs only the required one-media action DTO, supplies the
  selected ID, own module, empty extra fields and native radio information.
  It does not enqueue an offline like or copy account credentials.
- classes12.dex LX/0BUa;.A0F calls A00; LX/0PXc;.A01 constructs the media
  action path. classes3.dex LX/00l6;.A04/A03 correspond to save/unsave.
  The bridge uses the same save request factory and media type as A0F.
  The global save action is not collection-specific.
- classes33.dex Media.A41/A4A: has_liked/has_viewer_saved; A4G:
  like_and_view_counts_disabled; A6L/A66: like_count/comment_count; A39:
  caption; getId: actual media ID. Like count is omitted unless its visibility
  is explicitly known. Initial counts are native snapshots; own confirmed
  like changes adjust the local count, not a guarantee of a live global count.
- classes7.dex CommentsFetcher.A00 uses media/%s/comments/, native
  LX/03oN;.A03 builder, LX/048G; parser and LX/06J1; response.
  The parser's comments list A0M and next_max_id A0H are read. classes.dex
  LX/05na; serializes LX/05so;.A13 as pk, A17 as text and A0E as user.
  Only returned top-level text comments are shown; other media, reply trees,
  pinned items and alternate pagination modes are not claimed to be complete.
- LX/05hR;.EkW checks status == "ok". Request callback and scheduler are
  resolved using the existing selected-media patch. UI updates are based on
  acknowledged native responses; a timeout/failure on a mutation is ambiguous,
  not a confirmed rejection. The affected action is disabled until reopening.

The bridge does not broaden the existing selected-Reel fetch gate or add a
new HTTP stack. Social requests use the original authenticated UserSession
and request factories on the already-selected Media. The controller binds
canonical media+author identity, checks the original live activity session
before every operation and rejects mismatched identities. Only one request
may be pending. Backgrounding, closing, session changes, or missing source
disable/cancel actions; cancellation cannot undo a mutation that already
reached the server. No automatic mutation retry. Native session and media
are retained only in memory across Activity recreation, not serialized or
exported. Comments are memory-only, with a 1000-row/50-page bound.

## Remaining work

No false success: native contract inspection and source compilation do not
prove successful patch application or server behavior. The server may reject
an interaction because of missing contextual parameters or account limits;
native caches may remain stale until refresh. The strict source session
check may disable controls on some native screens. No live-account mutation,
real on-phone UI review, or real Instagram audio/Story regression has occurred.

Writing comments, replies, liking comments, native Direct share, sharing to
Story, collection selection, creator avatar/profile actions and native
reporting are not yet implemented. System share is a plain canonical link,
not a native Instagram share workflow. Do not unlock the pageable viewer to
obtain these features. Additional roadmap milestones precede the owner beta.

Source CI: [46507000772](https://github.com/dvicabi/Projects/actions/runs/46507000772).
See the CI result for current source test/compilation status.
