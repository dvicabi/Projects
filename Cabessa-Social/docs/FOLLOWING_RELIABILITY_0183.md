# Following directory reliability — 0.1.8.3

This change makes the account-selection directory distinguish a verified end of
Instagram's following list from missing metadata, a partial load, and a local
resource limit. It does not claim that the live list has been tested on a phone.

## A real request bug corrected

The old bridge passed `subscription_notification_management_page` as the third
argument to `LX/0Xbk.A00`, and passed null as the fourth. In the supported
Instagram 456.0.0.53.78 implementation the third argument is **query**. That could
filter the list by the literal module name instead of loading all following.

The exact native route `SubscriptionManagementRepository.B6y(String,String)`
and serializer `LX/0Xbk.A05` establish this order:

| `A00` argument | Emitted value | Evidence in native serializer |
| --- | --- | --- |
| 1: session | captured current session | `UserSession` |
| 2: path | `friendships/<current owner>/following/` | native path field |
| 3: query | null | `A05` p2 / v5 written to `query` |
| 4: context | `subscription_notification_management_page` | `A05` p3 / v6 |
| 5: continuation | captured cursor or null initially | `A05` p4 / v7 written to `max_id` |

The new standalone `Verified following directory pagination` patch owns all
eight `FollowingNative` bridges and the native callback overrides. The single
Reel patch depends on it. The bridge validates the exact current-owner path and
cursor before creating a native request, rejects an ended session, attaches the
native `LX/06z8` callback, and schedules with `LX/02yg.A04(LX/0lmd;I)`.

## Completion requires explicit native evidence

The native wrapper `LX/0HNp.getItems()` converts a missing `users` list to an empty
list. `LX/0HNp.EQT()` converts a missing `has_more` Boolean to false. Neither is
sufficient evidence that a list is complete.

`FollowingPageNative` instead checks the native success status and unwraps
`LX/0HNp.Hz7()` to the exact `LX/0HNo` model:

| Wire field | Nullable native getter / field | Meaning when missing |
| --- | --- | --- |
| `users` | `EA2()` / `A0l: List` | Invalid page, preserve existing directory |
| `has_more` | `CTs()` / `A0C: Boolean` | Unknown completion, preserve existing directory |
| `next_max_id` | `D1c()` / `A0b: String` | Valid only with explicit `has_more=false` |

The patch pins the parser `LX/0HNn.unsafeParseFromJson`, the constructor mapping,
nullable model getters, native callback signatures, and request serialization.
No parser mutation is required because these raw model values preserve null.
The response must acknowledge success via `LX/0HNp.EkW()`; the model's native
status base compares status with `ok`.

A continuing page needs a nonempty cursor, at most 4,096 characters, without
control characters. A final page requires explicit `has_more=false` and an empty
or absent cursor. Contradictory metadata, malformed users, status failure, stale
callbacks, or repeated cursors never mark the directory complete.

## Partial results, retries, and resource limits

- Each page is validated before its accounts or cursor are committed. A rejected
  page preserves the last valid partial list and its request cursor.
- A page may contain at most 500 accounts. This check runs before converting or
  iterating its users. Duplicate IDs update the username rather than duplicate
  an account.
- At most 10,000 accounts and 1,000 valid pages are retained per directory load.
  A nonfinal page that reaches either bound remains visible as partial. The UI
  must offer refresh, not promise a continuation that cannot pass the bound.
- Empty pages with a valid continuation are allowed. Five successive pages that
  add no account stop the automatic sequence as `no_progress`. An explicit retry
  keeps the last accepted cursor and resets that progress counter.
- Requests remain sequential with an 850 ms continuation delay and 20 second
  per-request timeout. There is no automatic error retry.
- Pause/stop cancel the active request, invalidate its ticket, and remove delayed
  continuation and timeout tasks. Starting while paused is ignored. Resume
  refreshes visibility and does not fetch automatically.
- Both native session identity and owner ID must still match. A replacement
  session for the same numeric owner also invalidates the old loader.
- Destruction unregisters lifecycle tracking and removes queued work. A native
  callback holds only a weak reference to the loader; late callbacks cannot
  restore a closed or replaced screen.

## Verification and limits

The focused JVM suite executes production directory and loader Java with Android
and native-boundary doubles. It covers full multi-page loading, 7,500 synthetic
accounts, renames, explicit exhaustion, missing/contradictory metadata, atomic
rejection, oversized pages before traversal, cursor cycles, resource limits,
no-progress stopping, timeout/retry, stale/duplicate callbacks, backgrounding,
destruction, account/session replacement, and resumed visibility. The three
page-native getter stubs are replaced only in a temporary test copy; the actual
page validation and loader state machine execute unchanged.

Run the relevant tests with the configured JDK:

```sh
python3 -m unittest discover -s tests -p 'test_following_*.py' -v
```

The reusable static DEX verifier checks the actual emitted eight request
bridges, three new native page bridges, two callback overrides, request argument
order, parser-to-model mapping, nullable fields, native status gating, and the
production loader's call to page validation:

```sh
python3 scripts/verify_following_dex.py diagnostic.apk --output following-dex.json
```

It requires `androguard==4.1.3`. The APK is supplied locally; no private APK or
account data is committed. An isolated diagnostic on the older signed clone is
useful evidence that this patch emits the expected DEX. It is not equivalent to
a complete production patch run on the stock base APK, an ART verification run,
a live Instagram response, or a signed release for installation.

Device acceptance still needs a real owner-following list across multiple pages,
including empty continuation responses if obtainable, background/foreground,
switching accounts and sessions, UI partial-state messages, and actual native
network cancellation. Missing/changed service fields intentionally stop as
partial; they cannot silently turn into a successful empty directory.

### Recorded static result for the final source bundle

The isolated patch application and `verify_following_dex.py` both passed against
production bundle SHA-256
`b122396b757d789fd883040128bff7e8eea749d7767d0de7acfd4d257e23f092`.
The diagnostic copy changed only
`com/feurstagram/patches/shared/Constants.class` to accept the existing clone's
package ID; production compatibility remains the supported stock package.
Exactly one patch applied, no patch failed, and all six audited Following source
hashes matched the final working sources, including the persistent hard-limit
state. Static inspection verified 14 exact native/extension classes, eight
request bridges, three page bridges, and two native callback overrides.
The unsigned diagnostic APK hash is
`d3cb8dad813ed35de72ed2de0e0b8f3e5acfe9503791dcb55d008d4f23865977`.
This result does not change the runtime/device limitations above.
