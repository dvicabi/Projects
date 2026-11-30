# Native Story access audit

This audit supports the source-only content-management change. It is not a
claim of a completed Android device test or a new signed APK.

## Inspected input

- Instagram base version: `456.0.0.53.78`.
- Existing signed Cabessa Social `0.1.6`, SHA-256:
  `8853331a7899bd84eb3ad28e3b89379ee283f6706d34aa269055b45c8ece7752`.
- The APK remains private. No APK bytes or decompiled implementation are stored
  in this source repository.

## Why response filtering needs a second boundary

Removing an author from a newly downloaded tray does not remove the native
Story objects already cached in memory. The common parser also serves profile
rings, highlights and links, and has no reliable account argument at the parser
hook. It must not borrow a foreground Activity's account while parsing a late
response for a different account.

The inspected native Story model has a common item-list accessor,
`LX/04nc.A0c(UserSession):List`. It receives the actual session on each access
and returns or rebuilds the cached Story-item list. The viewer wrapper
`LX/05nl.A03(UserSession, wrapper):List` calls that accessor. The current-item
and count paths use this list.

`StoryExclusionsPatch.kt` verifies the native classes, signatures, fields,
call relationships and known type strings before inserting the policy guard.
`StoryAccess` reads the author's stable ID from the native model and the live
owner ID from the supplied session. It uses the bounded cached Story policy
in `ScopedContentMutes`; it does not parse the full preferences on every frame.

## Guarded accessors

| Native path | Hidden-author result | Reason |
|---|---|---|
| `LX/04nc.A0c(UserSession):List` | Empty list before accessing the native cache | Fresh and cached Story-item delivery |
| `LX/04nc.A0K(UserSession):ReelItem` | `null`, already an allowed native result | Handles its empty-list/pending-item edge |
| `LX/04nc.A0L(UserSession,int):ReelItem` | Native unavailable-item placeholder | This indexed getter otherwise calls `List.get` without checking bounds |
| `LX/05nl.A0D`, `A0E`, `A0F` | The wrapper's existing native placeholder | Protects its three unchecked indexed accessors |
| `LX/04nc.DmK(UserSession):String` | `null`, already an allowed native result | This metadata path reads the cache directly |

The placeholder uses the same public constructor, native type constant and
identifier suffix as the inspected viewer wrapper. It carries no hidden
Story's `Media` object. Returning an empty list by itself would be insufficient
because already-created index-based callers can retain an old index.

## Call-site and direct-field review

A scan of all DEX files found 147 methods calling the common native item-list
accessor. Focused review of nearby indexed reads identified the unguarded model
getter above. A launcher helper, `LX/0C3l.A03`, derives an optional index through
an empty-safe list search, so an empty list produces no selected item there.
Other nearby reads use size, emptiness, iteration or index-of checks.

A separate direct-field scan found seven methods reading either the cached
`LX/04nc.A1J` list or the wrapper's `LX/05nl.A0c` placeholder. Apart from the
guarded accessor/metadata path, these reads inspect placeholder state or test
whether the cache is empty. The external request helper `LX/03WO.A00` proceeds
through `A0d`, which itself uses the guarded item-list accessor. The external
`LX/0EjX.A0S` read compares the current object with the native placeholder; it
does not retrieve cached Story media through that field.

This is a focused bytecode review, not formal proof of every possible native
rendering path.

## Scope and remaining acceptance checks

The native guard recognizes `user_reel`, `private_story`, `fan_club_story`,
`expiring_story_reel`, `highlight_reel` and `highlight_rewind_reel`. The owner's
own Stories are preserved. Archive, broadcast/live, advertisement, group,
effect-preview and unknown native model types are not classified as these
authored Story surfaces. Direct messages, feed media and the selected-Reel
player are not intercepted by these new native methods.

For a known Story with a verified owner and author, unreadable or uncertain
Story preferences hide its items until preferences can be verified again.
An unknown native model, missing author, missing/ended session or unrecognized
type cannot safely be attributed to a chosen account; it is left unchanged.
That limitation must not be presented as a guarantee that every future native
Story schema is covered.

Already-decoded media or a view holding a previously obtained `ReelItem` is not
actively cleared by these access guards. Refresh/reopen remains part of applying
the selection. A signed-in device check must cover fresh and cached tray taps,
profiles, highlights, Direct Story links, deep links, account changes and a
viewer restored from the background. Empty native placeholders and retained
pager indices must be checked for both visual leakage and crashes.

`tests/test_story_access.py` exercises the shipped Java guard with native-bridge
test doubles: current session identity, separate owner preferences, changes to
a cached model's selection, own Stories, recognized/unknown types, invalid
preferences and wrapper paths. It does not execute the native pager or prove
that generated smali verifies on Android.

## Emitted DEX verification

The final isolated diagnostic applied the Story exclusion patch and rebuilt all
DEX files successfully. Independent inspection of that output confirmed all
seven guard prefixes, register ranges and original-method branches, and all five
implemented public static native bridges. It also checked the native placeholder
constructor call and the live-session hasEnded/getUserId sequence. The scratch
bundle changed only package compatibility metadata for the already-cloned 0.1.6
input; production compatibility remains unchanged. See the
[structured verification record](STORY_NATIVE_DEX_VERIFICATION.json).
This is emitted-bytecode inspection, not an ART or signed-in runtime test.
