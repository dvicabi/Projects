# Isolated Reel native sheets — 0.1.8.2 source audit

## Status and scope

This change supplies two real, purpose-specific Instagram flows from the selected Reel: the native Direct recipient picker for a Reel card, and the native content-report flow with its own reasons and confirmation. It also exposes read-only creator metadata for a card inside the isolated player. It does not open the full creator profile.

Compilation and an isolated patch application to the inspected 0.1.6 APK succeeded. The emitted DEX was inspected for the expected selected-media bridges, the native host interception, and scoped navigation guards. This is source-level and bytecode evidence, **not** a signed 0.1.8.2 APK or an on-device interaction test. No live message or report was sent during this work.

The inspected APK is Cabessa Social 0.1.6, containing Instagram 456.0.0.53.78:

`8853331a7899bd84eb3ad28e3b89379ee283f6706d34aa269055b45c8ece7752`

## Integration contract

`ReelNativeRoutes.available(origin, session, media, selectedId, route)` performs a read-only precheck. `DIRECT = 1`; `REPORT = 2`. Direct additionally requires matching selected media in Instagram's native media cache. A missing or mismatched item is unavailable; it never becomes a URL-only send or another video.

`ReelNativeRoutes.launch(player, origin, session, media, selectedId, route)` must be invoked after the player has paused its MP4. It requires a usable focused player, the exact native owner/session, and the selected media. A true result means Android accepted a route launch. It is not a send/report receipt.

Call `ReelNativeRoutes.closeFor(player)` on player destruction, including configuration changes. A route is deliberately not restored after rotation or process death. No message draft, report selection, or send attempt is automatically replayed. Returning from a native sheet must leave playback paused until the user explicitly starts it.

`ReelRouteNative.creatorName`, `creatorBio`, and `creatorAvatar` read only the creator already attached to the selected native Media object. These can be absent or partial. The card must not imply a fully fetched profile and must not automatically turn biography text into unrestricted navigation.

## Exact native contracts

| Purpose | Inspected contract | Boundary |
| --- | --- | --- |
| Native host | `com.instagram.urlhandlers.sharesheet.ShareSheetUrlHandlerActivity` extends `BaseFragmentActivity`; its existing manifest entry is `exported=false` | Cabessa injects a nonce-gated branch immediately after native base `onCreate`; normal native uses continue unchanged. |
| Session arguments | `LX/01yB.A03(Bundle, LX/01xj)` | Uses the existing native in-process session locator. No cookie, password, signing key, or user-entered token is introduced. |
| Media cache | `MediaCache.A01(UserSession).A07(mediaId)` | Cache media must have the same numeric media and author identity. |
| Direct Reel type | `LX/03VY.A0V` = `CLIPS_SHARE`, wire `clip` | This is a native Reel card, not a text link. |
| Direct builder | `LX/0DCt.A06(session, type, module)` → `LX/0DCv` | Selected `Media` goes into `A03`; selected native ID goes through `A09` / `DirectShareSheetConstants.content_id`. |
| Direct presentation | `LX/0250.A0Q` → `LX/0Cpu.A01` → `LX/0Cpx.A03(Activity, Fragment)` | Uses a real native FragmentActivity rather than the plain Android player Activity. |
| Direct dismissal | `LX/0Gf7(host, 2)` | The existing native callback finishes the sheet host. |
| Direct auxiliary actions | `LX/0DJq.A02` | Returns no external/Story action row only for the owned Direct sheet. Existing Direct recipients and native send logic remain native. New group creation is disabled with the native supported flag. |
| Report target | `LX/09ks.A0D` = `CLIPS_POST`; `LX/09kq.A0V` = `MEDIA` | The report target is the selected media's numeric primary ID. |
| Report flow | `LX/0XKn.A01` → `LX/0XQK.A05` / `A00` | Uses native reasons, confirmation, and server-driven reporting UI; Cabessa does not invent a reason or construct a report submission. |
| Report dismissal/failure | `LX/0bdX(session, host, 4)` | The inspected native `FNC` path finishes on dismissal; `GLY` logs native load failure and finishes. |
| Creator metadata | `Media.A3T` → `User.A7b` / `A7E` / `A1q().getUrl()` | Native fields are `full_name`, `biography`, `profile_pic_url`; no full profile route. |

The patch verifies the pinned methods, field types, public access, relevant string anchors, enum anchors, expected host hierarchy, and guarded-method register layouts. An incompatible base is rejected rather than silently attempting another route.

## Navigation and playback boundaries

The standard `ReportExternalUrlHandlerActivity` was inspected and rejected for this feature. Its inherited `MainSessionUrlHandlerActivity` path constructs a `ClipsViewerConfig` and opens the native Clips viewer before the report dialog for media targets. The new code calls the report builder directly instead.

Native common Clips paths `LX/00qY.A08`, `A0D`, `A0E`, and `A0G` are guarded for the route's exact host Activity. These cover prefetch, ordinary viewer, modal viewer, and for-result viewer paths inspected in this base. Ownership is derived only by unwrapping the supplied Context, never by guessing the last resumed Activity. Unrelated Instagram screens do not acquire this route capability or lose their existing behavior.

The native Direct share fragment did not expose a named inline video/player launch in the inspected calls. Its extra external/Story actions are suppressed for this route, and common native viewer entries are blocked even for cached media. Existing global Reel request/video restrictions remain in force as another layer; they are not used as a substitute for a full-profile route restriction.

Manifest/resource inspection found that the host inherits `Theme.Instagram.Splash` → `Theme.Instagram` → `Base.Theme.Instagram` → `Base.Theme` → `Theme.AppCompat.DayNight.NoActionBar`, including day/night variants; no `windowIsTranslucent` override was found in that app style chain. Setting a black window background alone is not a lifecycle guarantee. Safety still relies on the isolated player's explicit pause and its existing opaque source-Story barrier.

The one-use handoff binds the original Activity, player Activity, exact session object, numeric owner, selected native media object, and canonical media/author ID. The pending launch expires after eight seconds. Native sheet recreation receives no saved fragments for a Cabessa nonce; it cannot reuse a consumed capability. Player or source destruction, session replacement, logout, owner change, media identity change, and route-host destruction revoke authority.

## Verification performed

- Full Java extension and Kotlin patch bundle compilation, D8 emission, and CLI bundle loading.
- Four behavioral permit test groups and nine deterministic coordinator lifecycle test groups. These exercise exact owner/session/media identity, wrong-session hosts, duplicate/recreated/stale nonce claims, ordinary native host behavior, owned and unrelated Context wrappers, origin/host/player destruction, rotation, timeout, launch failure, late media/cache changes, report target identity, logout, and native session exceptions.
- Isolated new-route patch application to the checksum-verified 0.1.6 APK with all native contract checks intact.
- DEX inspection confirmed the real `CLIPS_SHARE` path, selected Media and content ID, direct native reporting builder, absence of any native viewer call in either bridge, nonce interception ordering, the owned auxiliary-row guard, all four central viewer guards, and native creator metadata accessors.

For the diagnostic copy only, compatibility metadata targeted the existing Cabessa clone and the dependency on the already-applied player patch was omitted. The production source keeps the original Instagram compatibility requirement and its player-patch dependency. The diagnostic output remained unsigned and was not installed or offered as an update.

## Reproducibility and evidence

`native-routes-dex-verification-0.1.8.2.json` records the exact input APK hash, native patch source hash, diagnostic output hash, command flags, source-only diagnostic differences, and emitted-DEX assertions. It contains no machine-specific paths. The native patch snapshot has all contract checks intact; final Java lifecycle refinements are covered separately by the coordinator harness and must be included in the final full bundle.

Run `python3 -m unittest discover -s tests -p 'test_reel_native_routes*.py' -v` for the thirteen permit/coordinator cases. To reproduce native emission, compile the bundle, make a scratch copy with only the two documented diagnostic differences, and select only `Isolated Reel native social sheets` with Morphe using the recorded flags. Run `python3 scripts/verify_native_route_dex.py path/to/unsigned-diagnostic.apk` (with Androguard 4.1.3 available) for the bridge/guard assertions. The verifier performs no install or account action. Do not ship the diagnostic APK.

## Remaining device acceptance checks

A signed build on a test device still needs verification of native recipient search, single/multiple recipient selection, native server send receipt, cancellation, keyboard/draft behavior, report-reason loading and cancellation, report confirmation, accessibility, and the source Story/MP4 audio on return. Native failure, network loss, account switching, rotation, and app background/foreground behavior must be checked in the actual runtime. Server-driven native report/Direct UI may expose behavior that static inspection cannot prove.

Do not label a launch as a successful send/report. Do not describe the safe creator card as the full Instagram profile. Do not release solely on this diagnostic result.
