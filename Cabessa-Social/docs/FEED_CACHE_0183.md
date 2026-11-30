# Feed cache and viewed-state audit — 0.1.8.3

This source milestone adds account-scoped checks when Instagram delivers native
cached feed media, and fixes a local-storage failure that could change effective
viewed rules after a reported failed save. No APK is signed or installed by this
audit. The last signed Cabessa APK remains 0.1.6.

## Concrete defects and changes

### Retained feed candidates bypassed the response filter

The timeline JSON filter only sees network responses. A decoded feed row retained
in a native cache or delivery pool can be offered after the user changes local
feed exclusions or the viewed filter. The new `FeedCacheAccess` policy checks the
actual native cache/pool `UserSession`, the direct media author ID, the canonical
media/author key, local feed exclusions and viewed choices before allowing that
candidate. It also keeps cached Reels out of the main feed.

`FeedCacheNative.media` recognizes only the inspected `LX/07qg` native feed row
and uses its native `A08` media accessor. Non-media rows keep their native
behavior. Lists preserve survivor order and the original retained collection is
not mutated. Invalid identity, ended sessions, unreadable unconfirmed policy and
native accessor failures deny recognized media. There is no global Activity or
other-account fallback. A session is checked again after its policy is read.

An eligible cached candidate may create bounded account-scoped menu-delivery
evidence. Reading a cache never marks the post viewed and never writes a local
choice. Explicit viewed history remains independent of author exclusions and
Instagram like/save state. Story-only exclusions do not hide feed posts.

### A failed preferences commit can already change Android memory

`FeedPostState` previously returned a failed save without restoring the previous
preference values. Android-like `commit(false)` behavior can already have changed
the process memory map, so subsequent reads could apply an unconfirmed change.

The implementation now copies the confirmed prior state, attempts the update,
and attempts a synchronous rollback after a failed or throwing commit. If the
rollback cannot be confirmed, that account is quarantined from further edits
until a fresh process reads durable storage. The current process uses its last
confirmed effective policy. `Snapshot.valid` controls whether editing is safe;
`Snapshot.confirmed` separately records whether an effective policy is known.
An unconfirmed store is never interpreted as an empty history.

The native hot path uses at most eight owner policies. Confirmed writes invalidate
the relevant policy; an observed snapshot read failure also invalidates a
previously cached visible policy. The 10,000-mark capacity rejects a new mark at
the limit without silently discarding older marks. Existing marks, explicit
removal and no-op changes retain their prior behavior.

### Unknown stored feed rules must not make known posts visible

`FollowingMuteFilter` now snapshots `ScopedContentMutes.feedPolicyIds(owner)`.
This returns an immutable confirmed ID set, including the confirmed baseline
during an uncertain rollback, or `null` when no confirmed policy is available.
Only recognized root feed entries are withheld on an unknown policy. Foreign
rows, nested arrays, response status and every continuation field keep their
native values. An empty filtered page does not fabricate exhaustion or clear a
cursor. The existing bounded oversized-item fallback is unchanged.

The integration audit also found that `ResponseFilter.onResponse` previously
skipped the timeline filter entirely when the captured request owner was absent
or ambiguous. It now creates the scoped timeline filter for that case as well.
Missing, malformed or throwing owner capture and a reused request with changed
ownership therefore withhold recognized root feed rows. A valid captured owner
remains authoritative even if the current screen later changes accounts. Native
errors and non-timeline routes retain their original bodies.

`FeedAuthor` also rejects contradictory or invalid present `pk`, `pk_id` and `id`
fields. It no longer chooses the first plausible ID from an inconsistent author
object. Equivalent numeric/string IDs are accepted. Caption/tagged users cannot
grant direct-feed ownership or menu evidence.

## Exact native hooks

The native base is Instagram **456.0.0.53.78**, inspected from the known signed
Cabessa 0.1.6 input. The patch fails if the inspected signatures, fields,
instruction shapes or critical registers no longer match.

| Native method | Guard and ownership | Continuation behavior |
| --- | --- | --- |
| `FeedMediaCache$get$3.invokeSuspend` | Filter all three decoded-list returns using its final `FeedMediaCache.A01` session | Preserve resumed, normal and fallback return registers; retain native row order |
| `MainFeedCacheDataSource$coldStartCacheLoad$2$1.invokeSuspend` | Filter both lists immediately before the final native list join using `MainFeedCacheDataSource.A01` | Preserve suspension returns and the native timestamp register pair |
| `MainFeedPoolOptimized.A01` | Check the decoded candidate using pool `A00` session before the one-item selection limit | Hidden candidates branch to the original iterator `hasNext`, allowing a later eligible row to be considered |
| `MainFeedPoolLazy.A00` | Check the resolved candidate using pool `A00` session, including resumed coroutine calls | Hidden candidates use the existing rejected-ID set update and then the original iterator continuation |

`FeedMediaCache.A05`, named `getLazy` in the native diagnostics, was deliberately
excluded. It returns deferred `OneCacheItem` metadata. Filtering that list as if
it contained decoded posts would appear to add protection while doing no useful
author-policy check. The lazy pool guard instead runs after resolution.

The implementation does not alter a global `Media` getter, replace a single-item
result with an unexpected null, or force a rebind of already-mounted feed views.
Further cache routes and instant refresh behavior remain device acceptance work;
this audit does not claim that every possible cache path is covered.

## Validation evidence

The focused behavior suites pass 18 tests in total: four author-identity cases,
seven cache/network policy cases, five durable viewed-state cases, and the two
existing feed state/filter tests. They execute production policy and storage
classes with native boundaries replaced by doubles. Storage doubles write
memory before reporting disk failure and process-restart checks launch a second
JVM. The suites cover account isolation, exact-post filtering, Story/feed
independence, commit failure/exception and rollback failure, bounded history,
hot-cache invalidation, unchanged source buffers and cache collections,
unknown-row preservation, opaque cursors, and no implicit viewed marks.

The exact source bundle used for the native diagnostic is:

`08c4d10b7abd0a93813552c4426092cd15f83aa8847d6ec00184b1a3433c2fcf`

A later comparison bundle, `b122396b757d789fd883040128bff7e8eea749d7767d0de7acfd4d257e23f092`,
contains the same three cache source fingerprints, three compiled cache patch
classes and thirteen compiled cache-policy Java classes. The comparison is
recorded separately from the diagnostic inputs. The native diagnostic was not
repeated on that later bundle, and its result remains tied to `08c4…`. Subsequent
response-owner integration changes are covered by source tests and are not
presented as a new native diagnostic result.

The additional response integration test covers eight ownership scenarios at
three transport chunk sizes, plus native errors and foreign routes. It compares
the exact surviving response text, including whitespace around metadata, opaque
cursors, pagination values and nested content. All six response-filter tests
passed after this integration fix.

The isolated diagnostic applied **one** patch, with no patch failure, and rebuilt
**22 DEX files in FULL mode**. The output SHA-256 is:

`f7eb1a68b63bcdbbbc15acd5d4bffaa4cde43e533e0b59237ed0b8747698d508`

The scratch diagnostic changes only clone package compatibility metadata and
omits the already-applied player dependency. The native contract checks remain
unchanged. The two changed compiled bundle entries and all source hashes are in
[FEED_CACHE_0183_VERIFICATION.json](FEED_CACHE_0183_VERIFICATION.json).

The reusable verifier checks actual emitted calls, all eager returns, both cold
join inputs, the optimized skip target, the lazy rejected-ID continuation, native
register bounds and branch destinations:

```bash
python3 scripts/verify_feed_cache_dex.py patched.apk --output cache-audit.json
```

For an isolated diagnostic on the older APK, `--isolated-diagnostic` explicitly
records missing dependency bridges. The audited older APK has no updated native
owner/media-ID/author-ID bridges because their dependency patch was omitted.
Consequently, the isolated result proves insertion and DEX structure, and does
not prove a usable full 0.1.8.3 integration. The normal verifier refuses that
incomplete bridge state.

## Remaining acceptance work

Apply the complete bundle to the supported stock base, verify all native bridge
dependencies and ART loading, then exercise cold/prewarmed caches and both
delivery pools on a logged-in Android device. Check changing feed and viewed
choices while candidates are retained, switching accounts, restarting after a
storage problem, and scrolling through an all-filtered page with a valid next
cursor. Confirm subsequent pages still load and inspect when already-mounted
views refresh. No live Instagram request, account action, signature or device
installation was performed for this audit.
