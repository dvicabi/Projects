# Android framework smoke test

This separate test application compiles the **current production Java sources**
and runs them on Android. It does not package Instagram, use account credentials,
or sign with the Cabessa Social release key.

## Run

Required: JDK 17 or 21, Python 3, ffmpeg, Android platform 35, build-tools 35.0.0,
platform-tools and an already booted Android emulator. Set `ANDROID_HOME`, then:

```bash
bash validation/android-smoke/run.sh
```

For a slow software-only emulator, use `CABESSA_SMOKE_TIMEOUT_SCALE=4` with the
same command, or pass instrumentation argument `-e timeoutScale 4` directly.
The permitted scale is 1–8. It lengthens test assertion/Activity-monitor deadlines
and the delayed fixture response; production handoff, lookup and media timeouts
and every behavioral assertion remain unchanged. The synthetic video is 60 seconds
so software rendering time cannot accidentally finish it during control checks.
The result records the scale and fixture duration explicitly.
When the scale exceeds 1, the identical UI pass runs before playback checks, so
the screenshots remain available even if the software emulator later times out.
This changes test order only; it does not convert a failed assertion into a pass.
If the main pass fails, `run.sh` also runs a separate UI-only recovery pass before
the narrow render. The original failed result is preserved and the script still
exits unsuccessfully. This allows layout review while a lifecycle failure is
being diagnosed, without claiming that playback passed.

The test APK targets API 37, like the inspected Instagram base. The platform 35
compile library suffices because the extension uses no newer APIs. The runner
temporarily changes emulator display size and density for the narrow render and
resets both settings on exit. Run only against a disposable emulator.

## Meaningful checks

1. An opaque production `SingleReelActivity` stops its synthetic caller before
   preparing or starting the shared video. The caller deliberately continues
   playing audio during `onPause` and pauses only after `super.onStop()`.
   It also checks that the shared decoder is not constructed inside that super
   callback before the caller's remaining stop logic runs.
   The actual TextureView must contain the known synthetic video color before
   the player screenshot is accepted; a playback flag alone is insufficient.
2. The actual playback button pauses and resumes a real `MediaPlayer`.
3. Covering the player with another opaque Activity releases its decoder;
   returning prepares a paused player and requires an explicit Play tap.
4. Actual `Activity.recreate()` retains position without autoplay.
5. Android Back closes the player and returns to the synthetic source.
6. An unavailable local media file leaves no decoder running; Back still works.
7. A delayed loopback media response arriving after the player is covered cannot
   restart background playback.
8. The source is stopped before a metadata lookup begins. While that lookup
   remains pending, Back cancels it and revokes the scoped request capability;
   a late callback cannot reopen the player.
9. Reusing a previous player's Intent after its handoff closed cannot prepare
   the saved media URL. This is a real stale-Intent test, not a simulated process kill.
10. Replacing the source's synthetic session with a different session object
    for the same owner revokes playback when the covered player resumes.
11. Covering the player dismisses its real More dialog and clears queued menu
    actions. Returning does not reopen the dialog or autoplay.
12. Explicitly delivered Copy/Close callbacks from the old dialog cannot mutate
    a synthetic clipboard sentinel, close the returned player, or replace its
    fresh menu. Listener delivery is itself asserted.
13. Copy from the current focused menu is a positive control: after the menu
    closes and the player regains focus, the clipboard contains exactly the
    selected synthetic shortcode's canonical URL. Playback remains paused.
14. Replacing the synthetic session while More is focused, then delivering a
    source completion through production `presentSource`, dismisses the dialog,
    releases the decoder and cancels queued actions. Back waits for actual focus.

The test also renders actual production inbox buttons, profile shortcut, settings
and hidden-account pages in Hebrew and English, light and dark themes. A second pass uses a genuine
320dp display width with 130% font scale. The harness application sets
`supportsRtl=true`, matching the release. Actual view direction is asserted for
the Hebrew/English shell, inbox controls, profile control and settings page.
The `he` render deliberately uses a Hebrew Activity context with an English
process default, exercising per-app language selection. Additional `he-system`
renders use Hebrew for both. The process locale is restored after rendering.
Button/switch accessibility targets and inbox ellipsis are checked
programmatically; screenshots still require visual review. The active accessibility
root is polled for up to 3 seconds (scaled only by the documented timeout option)
to allow UiAutomation to connect after a display-density change; a missing or
different-app hierarchy still fails the check.

The content-management fixture seeds three synthetic following accounts into
the real screen, with Feed-only, Story-only and Both exclusions. All nine actual
checkbox states, RTL/LTR direction and their touch targets are asserted in every
render variant. A second content screenshot scrolls to the actual choices,
requires all three first-account checkboxes to be fully visible, and waits for
a submitted frame. It then samples actual compositor screenshots until the
checked indicator appears at its exact screen bounds and saves that accepted
bitmap. Main-thread idleness and animation-frame callbacks alone can precede
the displayed scroll; a missing indicator times out as a failure.
The compact page must initially expose at least one complete account choice
without scrolling. Actual Hidden/search actions preserve the Story-only fixture;
opening and collapsing the options panel preserves all three saved selections.
Enabling the manually-viewed filter must save it and leave its notice outside
the collapsed panel. An additional screenshot renders the expanded options.
Each display pass has 36 UI screenshots across the six language/theme variants,
72 across both displays, plus 3 player/lookup/error images in the main run.
This replaces the older legacy-name-only fixture, which no
longer exercised the current account-based choices. Native following requests
are not made. Explicit synthetic player actions wait for the source window to
regain focus, as a real user tap would require; production checks stay intact.

## Scope and test double

`SingleReelSource` is replaced in the test APK. Its test implementation
accepts local fixture files and a loopback HTTP server; **this replacement is
never compiled into the release APK**. Production URL authorization remains
covered by `tests/test_single_reel_source.py`. Two empty patch-time native request
bridge bodies (`nativeFetch` and `nativeCancel`) are replaced by a pending test
request; all loader lifecycle and request authorization code remains unchanged.
`FollowingNative.session` and `owner` are also replaced at their empty patch-time
bridge bodies to identify only the synthetic source/UI Activities. This gives the
real handoff and player a controllable account identity; it does not bypass their
ownership, source-stop, replacement-session or revocation logic. The fixture uses
no real account and contains no authentication material.
Original production source hashes and exact override descriptions are recorded
in `build/android-smoke/source-receipt.json`.

The test launches the production package-private handoff entry point. It does not
exercise the native Instagram media lookup bridges, Story controller, network
stack or patch bytecode. Therefore passing demonstrates framework lifecycle and
control behavior with a synthetic caller; it does not prove real Story playback
on the user's device.

## Outputs

Results are written to the test app's private `files/smoke-results` directory
and collected with `run-as com.dvircab.social.smoke`. The collector creates one
fixed archive in that same test app's private files, records its device SHA-256,
and permits at most three transfers of that exact archive. It accepts only a
successful transfer with matching bytes, then extracts to a staging directory
and publishes the complete directory. Links, special files, duplicate names and
escaping paths are rejected in addition to Python's `data` filter. Each failed
attempt remains in the transport receipt; instrumentation is never rerun by a
transfer retry, and its result JSON remains unchanged. This package alone is
debuggable; production release flags are unchanged. An unavailable emulated
external storage volume cannot prevent result creation. Installation uses
`--no-incremental` to avoid the optional incremental-install transport. No private
data from another application is read.

- `build/android-smoke/device-results/smoke-result.json`: framework results.
- `build/android-smoke/device-results/*.png`: production Views rendered inside
  the explicitly labeled test shell, plus player and error screens.
- `build/android-smoke/narrow-results/smoke-result-narrow.json` and `*.png`:
  narrow-display/large-text render results.
- `build/android-smoke/*-results-transport.json`: remote snapshot hash, every
  transfer attempt's hash/byte count/exit status, extraction outcome and cleanup.
  A verified `*-results.tar` is retained locally for transport diagnostics.
- When needed, `build/android-smoke/recovery-results/` and `ui-recovery.txt`:
  independent UI-only evidence collected after a failed main pass.
- `build/android-smoke/instrumentation.txt`, `narrow-render.txt` and
  `android-crashes.txt`: runtime diagnostics.
- `media-logcat.txt`: Android media/codec diagnostics. An assertion timeout also
  records the active production player's lifecycle and preparation state and
  captures the failure screen, without exposing media URLs or native sessions.

The scripts fail when instrumentation crashes, required assertions fail,
collection cannot verify a complete archive, or the structured result is missing.
Transport success cannot turn a failed instrumentation result into a pass. Prior
app data is cleared before the initial run so a stale result cannot pass a new run.
