# Isolated Reel comment contracts

## Evidence and scope

The 0.1.8.2 source milestone was inspected against the existing signed Cabessa
Social 0.1.6 APK, based on Instagram **456.0.0.53.78**. The input APK SHA-256 is
`8853331a7899bd84eb3ad28e3b89379ee283f6706d34aa269055b45c8ece7752`.

`ReelCommentActionsPatch.kt` validates the native method descriptors, public
field types, request paths, parser keys and metadata serialization anchors
before replacing `ReelCommentNative` stubs. The stubs fail closed when this patch
has not been applied. These are source and bytecode compatibility guarantees;
they do not establish acceptance by a live Instagram account or successful
behavior on a physical Android device.

The controller owns the selected media, current session, request lifetime and
provenance of every actionable comment. The bridge only builds native requests
and reads native response metadata. It does not dispatch automatically, launch
a comment Activity, instantiate a Reel pager, issue a raw HTTP request, or
extract account credentials.

## Native requests

| Action | Native request | Parser / result | Evidence in the inspected client |
| --- | --- | --- | --- |
| Create text comment or reply | POST `media/{selected_media_id}/comment/` | `LX/0N3o` / `LX/0L5o` | `CommentPostingRequestExtensionsKt.A00/A01`, also legacy `LX/0SMm.A00` |
| Like or unlike a comment | POST `media/{comment_id}/comment_like/` or `comment_unlike/` | `LX/0ErS` / `LX/0ErY` | `LX/054i.FV8` |
| Earlier replies | GET `media/{selected_media_id}/comments/{root_comment_id}/inline_child_comments/`, optional `max_id` | `LX/0N3U` / `LX/0L5X` | `MediaChildCommentNetworkFetcherKt.A00` |
| Later replies | Same GET, independent optional `min_id` | Same | Same |

Comment-like paths use a **comment ID**, despite the `media/` prefix. The bridge
does not substitute a media ID there. The controller must prove that the target
comment came from the selected Reel's response before constructing this request.

Creation sends the entered `comment_text` and one immutable UUID as both
`idempotence_token` and `comment_creation_key`. A reply sends the exact
`replied_to_comment_id`; it is not a `parent_comment_id` parameter. The string
table lookup `LX/0000.A00(792)` and the legacy `LX/0Ch0.DSd()` call verify this
mapping. The UI/controller separately distinguish a thread's root from a reply
target. No automatic repost or offensive-comment override is added.

The native request factory receives the actual `UserSession`. Creation and
comment likes use the same native parser for success and error responses and
enable the native `LX/06t9.A0V` serialization flag. In `LX/06t9.A05`, this flag
selects the native `signed_body` parameter representation and session `_uid`.
No local substitute for signing or session headers is implemented.

Creation carries the native radio type and available selected-media inventory
and logging context. Carousel, cross-post and carousel-child flags are false
for this isolated Reel text composer. GIFs, attached media, text-app
cross-posting and carousel-specific mentions are outside this text-only path.

## Actual composition metrics

The native `LX/0SWM` text watcher starts a monotonic timer at the first nonempty
edit. It increments its deletion counter when a new UTF-16 text length is
smaller than the preceding length. At submission it reads elapsed composition
time. The new composer follows those observed semantics using its actual edit
events, then passes duration and deletion count to the bridge.

The native `LX/0qxJ.A00(long, int, int)` method receives composition duration,
`text.length()` and deletion count and generates `user_breadcrumb` internally.
The patch does not copy or expose the native key, fabricate typing metrics, or
write a separate breadcrumb algorithm. A failed native breadcrumb prevents
request construction. The local **2,200 Unicode code-point limit** is a product
bound, not evidence that every server-side restriction has been reproduced.

## Response identities and acknowledgement

| Value | Native location | Important distinction |
| --- | --- | --- |
| Comment ID | `LX/05so.A13` | Must be a valid, stable ID before a row is actionable |
| Author | `LX/05so.A0E` → `User.A7M()` | Creation must match the current account, not just a displayed username |
| Text | `LX/05so.DwL()` | Creation confirmation binds to the submitted text |
| Media ID | `LX/05so.A0z` | Nullable `media_id`; absent is not proof of a match |
| Replied-to ID | `LX/05so.A15` | Nullable `replied_to_comment_id`; not invented from the current UI |
| Comment token | `LX/05so.A0y` | Nullable `idempotence_token` |
| Created comment | `LX/0L5o.A00` | Available only after native status and error checks |
| Creation token echo | `LX/0L5o.A01` | `comment_creation_key`, distinct from the comment ID |
| Comment liked state | `LX/05so.A0L` | Nullable `has_liked_comment`; unknown must stay unknown |
| Like count | `LX/05so.A0l` | Nullable `comment_like_count` |
| Child count | `LX/05so.A0i` | Nullable `child_comment_count`; not a pagination cursor |

`createdComment()` requires the expected native response class, `status=ok`,
comments not disabled, and no nonempty `comment_error_key` (`A02`), `cause`
(`A03`), `comment_post_error` (`A04`) or `mitigation` (`A05`).
`likeAcknowledged()` requires the native comment-like result
class, `status=ok`, and no `comment_like_error_key` / `comment_unlike_error_key`.
A transport success alone cannot confirm either action.

Metadata fields may be absent. The native reply reader itself supplies the
requested root separately when converting returned comment rows. An exact
request-bound response, validated current account and a matching creation UUID
can support a bounded fallback when optional media/replied-to fields are absent.
A contradictory present field must always reject the result. Display text or
a username alone cannot prove a successful submission. A timeout or ambiguous
response retains the draft and blocks another send until an explicit matching
server row is reconciled by the controller.

## Reply pages and incomplete responses

Reply pages expose **two independent directions**:

| Direction | More flag | Cursor field | Request key |
| --- | --- | --- | --- |
| Earlier / head | `LX/0L5X.A05` (`has_more_head_child_comments`) | `A02` (`next_max_child_cursor`) | `max_id` |
| Later / tail | `LX/0L5X.A06` (`has_more_tail_child_comments`) | `A03` (`next_min_child_cursor`) | `min_id` |

The response constructor defaults both booleans to false and `child_comments`
to an empty list. Reading those defaults would incorrectly turn missing
metadata into an apparently empty or finished thread. The patch therefore adds
three synthetic presence fields and sets each immediately after the verified
native parser assignment. It preserves the original fields and branch behavior.

`repliesPageValid()` requires native `status=ok`, explicit presence of the child
list and both more flags, and a nonempty cursor of at most 4,096 UTF-16 code
units whenever its direction has more replies. Control characters are rejected.
Callers check page validity before interpreting a null cursor as exhausted.
Head and tail cursors are kept separately per root; loading one direction must
not overwrite the other. Fetches remain explicit user actions.

## Verification and limits

The focused JVM test `test_reel_comment_native.py` executes the real cursor
validation boundary with omitted flags, explicit exhaustion, opaque tokens,
missing cursors, control characters and size bounds. It passed. An isolated
application of **only this new patch** also passed against the pinned input,
including a full DEX rebuild. Inspection of the emitted DEX verified all 18
native bridge methods and the three parser presence hooks. The compact
[diagnostic report](native-comment-diagnostic-0.1.8.2.json) records the exact
source and bundle hashes; its [log excerpt](native-comment-diagnostic-0.1.8.2.log)
records the selected patch and rebuild result.

The diagnostic changed only compiled compatibility metadata in a scratch copy
of the bundle, to target the already-cloned input. Production compatibility
remains the exact stock Instagram package/version. The older APK still has
two-instruction stubs for the later social like/save/comment-list/dispatch
bridges; the report explicitly records those. The unsigned diagnostic therefore
does not constitute an installable 0.1.8.2 release or a test of the full social
flow. The complete patch set still requires its stock-base build and device
acceptance pass. Neither compilation nor the pure boundary test executes the
native network stack.

There have been no live comment creations, replies or likes during development.
Server rejection, rate limiting, account challenges, comment moderation and
runtime behavior still require a later on-device acceptance pass with explicit
user actions. A failed or ambiguous action must remain visibly unconfirmed.
