package com.feurstagram.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.LocaleList;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageButton;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** No AndroidX, simulated lifecycle calls or private-account traffic. */
public final class SmokeInstrumentation extends Instrumentation {
    private Bundle options;
    private final List<String> checks = new ArrayList<>();
    private final List<String> screenshots = new ArrayList<>();
    private File output;
    private String suffix;
    private int timeoutScale = 1;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); options = arguments == null ? new Bundle() : arguments; start(); }

    @Override public void onStart() {
        JSONObject result = new JSONObject();
        int exit = Activity.RESULT_CANCELED;
        try {
            suffix = options.getString("suffix", "");
            timeoutScale = Integer.parseInt(options.getString("timeoutScale", "1"));
            require(timeoutScale >= 1 && timeoutScale <= 8, "timeoutScale must be1..8");
            // An unavailable emulated external volume must not prevent tests.
            // The runner extracts only this debuggable synthetic app's results.
            output = new File(getTargetContext().getFilesDir(),"smoke-results");
            if (!output.isDirectory() && !output.mkdirs()) throw new IllegalStateException("No private test output directory");
            boolean screenshotsOnly = "true".equals(options.getString("screenshotsOnly"));
            // Secure actual UI evidence before timing-sensitive media checks on
            // software-only emulators. The same assertions still determine pass/fail.
            boolean screenshotsFirst = timeoutScale > 1 && !screenshotsOnly;
            result.put("screenshots_first", screenshotsFirst);
            if (screenshotsFirst) renderUi();
            if (!screenshotsOnly) {
                exercisePlayback();
                try (LocalDataSmoke local = new LocalDataSmoke(this, checks)) { local.exercise(); }
            }
            if (!screenshotsFirst) renderUi();
            result.put("status", "passed");
            exit = Activity.RESULT_OK;
        } catch (Throwable error) {
            try { result.put("status", "failed"); result.put("error", trace(error)); } catch (Exception ignored) {}
            try { if (output != null) screenshot("failure"); } catch (Throwable ignored) {}
        }
        try {
            result.put("framework_checks", new JSONArray(checks));
            result.put("timeout_scale", timeoutScale);
            result.put("result_storage", "test-app-private-files/smoke-results");
            result.put("fixture_duration_seconds", 60);
            result.put("screenshots", new JSONArray(screenshots));
            result.put("scope", "Actual Android Activity/MediaPlayer, local preference tools, document Activity results, ContentResolver IO and follower review/confirmation/readback UI with synthetic fixtures; not real Instagram account integration");
            result.put("test_doubles", "Local video resolver, empty nativeFetch/nativeCancel bridges, synthetic FollowingNative session/owner bridges, and an instrumented private two-file picker/provider; actual handoff, playback, onboarding, local ownership, codec and IO are production code. Same-UID URI grants do not prove cross-app or vendor-picker compatibility. Relationship directory, status and write bridges are in-memory synthetic callbacks; no live account or native service request is tested");
            Files.write(new File(output, "smoke-result" + (suffix.isEmpty() ? "" : "-" + suffix) + ".json").toPath(), result.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) { exit = Activity.RESULT_CANCELED; }
        Bundle report = new Bundle();
        report.putString("stream", "\n" + result.toString() + "\n");
        finish(exit, report);
    }

    private void exercisePlayback() throws Exception {
        SmokeHostActivity origin = (SmokeHostActivity) startActivitySync(intent(SmokeHostActivity.class));
        await("synthetic Story starts", 5000, () -> SmokeHostActivity.resumed && origin.sourcePlayer.isPlaying());
        String fixture = Uri.fromFile(SmokeHostActivity.fixture(origin)).toString();
        SingleReelActivity viewer = launch(origin, fixture);
        await("caller stops before player starts", 8000, () -> {
            if (playing(viewer)) {
                require(SmokeHostActivity.stopped && SmokeHostActivity.stoppedAt > 0, "Player started before source onStop");
                require(!SmokeHostActivity.preparedBeforeStopReturned, "Player prepared inside caller super.onStop before its cleanup finished");
                require(!origin.sourcePlayer.isPlaying(), "Source and shared player overlap");
                return true;
            }
            return false;
        });
        await("real fixture video frame reaches TextureView", 8000, () -> hasFixtureFrame(viewer));
        checks.add("opaque_handoff_waits_for_caller_stop_before_media_start");
        screenshot("shared-player");
        main(() -> { ((Button) field(viewer, "playback")).performClick(); return null; });
        await("explicit pause", 3000, () -> !playing(viewer));
        SystemClock.sleep(250);
        require(main(() -> !playing(viewer)), "Paused player restarted");
        main(() -> { ((Button) field(viewer, "playback")).performClick(); return null; });
        await("explicit play", 3000, () -> playing(viewer));
        checks.add("actual_pause_and_play_controls");

        // Synthetic metadata supplies only a share shortcode, never an account
        // credential or native social action. The actual Android dialog owns focus.
        main(() -> {
            viewer.presentSource(fixture,"fixture_creator","CAB123");
            clipboard(viewer).setPrimaryClip(android.content.ClipData.newPlainText("Synthetic fixture","cabessa-menu-sentinel"));
            return null;
        });
        AlertDialog oldMenu = openMore(viewer);
        await("opening More pauses playback",3000,()->!playing(viewer));
        SmokeCoverActivity cover = cover(viewer);
        await("covered player releases decoder", 5000, () -> field(viewer, "player") == null);
        require(main(()->!oldMenu.isShowing()&&field(viewer,"secondaryDialog")==null),
                "Covered player retained its secondary dialog");
        require(main(()->(Integer)field(viewer,"pendingPlayerAction")==0),"Covered player retained a queued menu action");
        main(() -> { cover.finish(); return null; });
        await("return prepares without autoplay", 5000, () -> (Boolean) field(viewer, "prepared"));
        SystemClock.sleep(300);
        require(main(() -> !playing(viewer)), "Player autoplayed after returning from background");
        require(main(() -> !origin.sourcePlayer.isPlaying()), "Hidden Story resumed beneath returned player");
        checks.add("covered_player_releases_and_return_requires_explicit_play");
        checks.add("secondary_menu_is_dismissed_when_player_is_covered");

        AlertDialog freshMenu=openMore(viewer);
        main(()->{
            // Deliver both stale Copy and stale Close callbacks after a fresh
            // menu has acquired focus. The only clipboard is this disposable
            // emulator's synthetic sentinel; no external app is opened.
            android.widget.ListView oldList=oldMenu.getListView();
            require(oldList.getAdapter().getCount()==3,"Expected synthetic Share/Copy/Close options");
            require(oldList.performItemClick(null,1,oldList.getAdapter().getItemId(1)),"Stale Copy callback was not delivered");
            require("cabessa-menu-sentinel".equals(clipboardText(viewer)),"Stale Copy changed the clipboard");
            int close=oldList.getAdapter().getCount()-1;
            require(oldList.performItemClick(null,close,oldList.getAdapter().getItemId(close)),"Stale Close callback was not delivered");
            return null;
        });
        waitForIdleSync();
        require(main(()->!viewer.isFinishing()&&freshMenu.isShowing()&&field(viewer,"secondaryDialog")==freshMenu
                &&(Integer)field(viewer,"pendingPlayerAction")==0),"Stale menu callback acted on the returned player");
        checks.add("stale_secondary_menu_callbacks_cannot_copy_close_or_replace_current_menu");
        main(()->{
            android.widget.ListView currentList=freshMenu.getListView();
            require(currentList.performItemClick(null,1,currentList.getAdapter().getItemId(1)),"Current Copy callback was not delivered");
            return null;
        });
        await("current Copy waits for player focus",3000,()->viewer.hasWindowFocus()
                &&(Integer)field(viewer,"pendingPlayerAction")==0
                &&ReelDetails.shareUrl("CAB123").equals(clipboardText(viewer)));
        require(main(()->!playing(viewer)),"Menu action autoplayed media");
        checks.add("current_menu_copy_works_for_selected_reel_after_player_regains_focus");
        main(() -> { ((Button) field(viewer, "playback")).performClick(); return null; });
        await("resume after cover", 3000, () -> playing(viewer));
        SystemClock.sleep(500);
        main(() -> { ((Button) field(viewer, "playback")).performClick(); return null; });
        long before = main(() -> (long) ((MediaPlayer) field(viewer, "player")).getCurrentPosition());
        ActivityMonitor recreation = addMonitor(SingleReelActivity.class.getName(), null, false);
        main(() -> { viewer.recreate(); return null; });
        SingleReelActivity restored = (SingleReelActivity) waitForMonitorWithTimeout(recreation, scaled(5000));
        removeMonitor(recreation);
        require(restored != null && restored != viewer, "Recreation did not create a fresh Activity");
        await("recreated player prepared and sought", 5000, () -> (Boolean) field(restored, "prepared") && !(Boolean) field(restored, "restoringPosition"));
        require(main(() -> !playing(restored)), "Recreated player autoplayed");
        long after = main(() -> (long) ((MediaPlayer) field(restored, "player")).getCurrentPosition());
        require(Math.abs(after - before) < 700, "Recreation lost playback position: " + before + " -> " + after);
        checks.add("activity_recreation_preserves_position_without_autoplay");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("Back returns source", 5000, () -> restored.isDestroyed() && SmokeHostActivity.resumed && origin.sourcePlayer.isPlaying());
        checks.add("back_releases_shared_decoder_and_returns_to_source");

        ActivityMonitor staleMonitor=addMonitor(SingleReelActivity.class.getName(),null,false);
        main(()->{origin.startActivity(new Intent(restored.getIntent()));return null;});
        SingleReelActivity stale=(SingleReelActivity)waitForMonitorWithTimeout(staleMonitor,scaled(5000));
        removeMonitor(staleMonitor);
        require(stale!=null,"Stale handoff test Activity did not start");
        await("stale saved URL rejected without live handoff",5000,()->(Boolean)field(stale,"failed"));
        require(main(()->field(stale,"player")==null),"Stale handoff prepared a decoder");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("stale handoff Back returns source",5000,()->SmokeHostActivity.resumed);
        checks.add("stale_handoff_cannot_reopen_saved_media_url");

        SingleReelActivity missing = launch(origin, "file:///not-a-real-video-cabessa-test.mp4");
        await("unavailable media shows failure", 5000, () -> (Boolean) field(missing, "failed"));
        require(main(() -> field(missing, "player") == null && !origin.sourcePlayer.isPlaying()), "Failure leaked a decoder or resumed hidden source");
        screenshot("unavailable-player");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("error Back returns source", 5000, () -> SmokeHostActivity.resumed && origin.sourcePlayer.isPlaying());
        checks.add("unavailable_media_fails_closed_and_back_returns");

        byte[] bytes = Files.readAllBytes(SmokeHostActivity.fixture(origin).toPath());
        try (SlowFixtureServer server = new SlowFixtureServer(bytes, scaled(2000))) {
            SingleReelActivity slow = launch(origin, server.url());
            await("delayed fixture requested", 5000, () -> server.requested);
            SmokeCoverActivity delayedCover = cover(slow);
            await("preparing decoder released when covered", 5000, () -> field(slow, "player") == null);
            SystemClock.sleep(scaled(2400));
            require(main(() -> field(slow, "player") == null && !origin.sourcePlayer.isPlaying()), "Late response restarted hidden video");
            main(() -> { slow.finish(); delayedCover.finish(); return null; });
            await("late response test returns source", 5000, () -> SmokeHostActivity.resumed);
            checks.add("late_preparation_cannot_restart_background_playback");
        }
        SmokeNativeBridge.last = null;
        await("source window focused before selected metadata action",5000,origin::hasWindowFocus);
        ActivityMonitor lookupMonitor = addMonitor(SingleReelActivity.class.getName(), null, false);
        main(() -> { SharedReelLoader.openFromStory(origin, FollowingNative.session(origin), "123456_789", null); return null; });
        SingleReelActivity lookup = (SingleReelActivity) waitForMonitorWithTimeout(lookupMonitor, scaled(6000));
        removeMonitor(lookupMonitor);
        require(lookup != null, "Pending lookup did not open the opaque Activity first");
        await("metadata lookup waits for caller stop", 5000, () -> SmokeNativeBridge.last != null);
        SmokeNativeBridge.Pending pending = SmokeNativeBridge.last;
        require(pending.originStoppedBeforeFetch, "Native metadata lookup ran while Story source still played");
        require(main(() -> field(lookup,"player") == null && !origin.sourcePlayer.isPlaying()), "Pending lookup owns an unwanted decoder");
        screenshot("shared-lookup");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("Back cancels metadata lookup", 5000, () -> lookup.isDestroyed() && pending.cancellations > 0 && SmokeHostActivity.resumed);
        require(main(() -> !SharedReelRequestGate.allows(pending.uri)), "Metadata request capability survived closing player");
        main(() -> { pending.callback.failure(new Object()); return null; });
        SystemClock.sleep(300);
        require(main(() -> SmokeHostActivity.resumed && origin.sourcePlayer.isPlaying()), "Late metadata callback reopened the player");
        checks.add("source_stops_before_pending_metadata_lookup_and_back_revokes_request");

        SingleReelActivity switched=launch(origin,fixture);
        await("account replacement fixture starts",5000,()->playing(switched));
        SmokeCoverActivity switchCover=cover(switched);
        main(()->{origin.session=new SmokeNativeBridge.Session("100");switchCover.finish();return null;});
        await("same-owner replacement session revokes playback",5000,()->(Boolean)field(switched,"failed"));
        require(main(()->field(switched,"player")==null&&!origin.sourcePlayer.isPlaying()),"Replacement session retained private playback");
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("revoked player Back returns source",5000,()->SmokeHostActivity.resumed);
        checks.add("same_owner_replacement_session_revokes_playback_on_return");

        SingleReelActivity identityViewer=launch(origin,fixture);
        await("dialog ownership fixture starts",5000,()->playing(identityViewer));
        main(()->{identityViewer.presentSource(fixture,"fixture_creator","CAB123");return null;});
        AlertDialog identityMenu=openMore(identityViewer);
        main(()->{
            origin.session=new SmokeNativeBridge.Session("100");
            // A delayed source completion must recheck the production handoff
            // identity while the real dialog is still in the foreground.
            identityViewer.presentSource(fixture,"fixture_creator","CAB123");
            return null;
        });
        await("identity loss closes current menu",5000,()->(Boolean)field(identityViewer,"failed")
                &&!identityMenu.isShowing()&&field(identityViewer,"secondaryDialog")==null);
        require(main(()->field(identityViewer,"player")==null&&(Integer)field(identityViewer,"pendingPlayerAction")==0),
                "Expired dialog ownership retained decoder or queued action");
        await("expired dialog returns player focus",3000,identityViewer::hasWindowFocus);
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("expired dialog Back returns source",5000,()->SmokeHostActivity.resumed);
        checks.add("replacement_session_dismisses_focused_secondary_dialog_on_source_completion");
        main(() -> { origin.finish(); return null; });
        waitForIdleSync();
    }

    private AlertDialog openMore(SingleReelActivity viewer) throws Exception {
        await("player focused before More",3000,viewer::hasWindowFocus);
        main(()->{((ImageButton)field(viewer,"moreButton")).performClick();return null;});
        await("More dialog shown and focused",3000,()->{
            AlertDialog dialog=(AlertDialog)field(viewer,"secondaryDialog");
            return dialog!=null&&dialog.isShowing()&&dialog.getWindow()!=null
                    &&dialog.getWindow().getDecorView().hasWindowFocus();
        });
        return main(()->(AlertDialog)field(viewer,"secondaryDialog"));
    }

    private android.content.ClipboardManager clipboard(Activity activity) {
        return (android.content.ClipboardManager)activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
    }
    private String clipboardText(Activity activity) {
        android.content.ClipData clip=clipboard(activity).getPrimaryClip();
        return clip==null||clip.getItemCount()==0?null:String.valueOf(clip.getItemAt(0).getText());
    }

    private SingleReelActivity launch(SmokeHostActivity origin, String url) throws Exception {
        await("source window focused before explicit player action",5000,origin::hasWindowFocus);
        ActivityMonitor monitor = addMonitor(SingleReelActivity.class.getName(), null, false);
        main(() -> { SingleReelPlayer.launch(origin, url); return null; });
        SingleReelActivity viewer = (SingleReelActivity) waitForMonitorWithTimeout(monitor, scaled(6000));
        removeMonitor(monitor);
        require(viewer != null, "SingleReelActivity did not launch");
        return viewer;
    }

    private SmokeCoverActivity cover(Activity viewer) throws Exception {
        ActivityMonitor monitor = addMonitor(SmokeCoverActivity.class.getName(), null, false);
        main(() -> { viewer.startActivity(new Intent(viewer, SmokeCoverActivity.class)); return null; });
        SmokeCoverActivity cover = (SmokeCoverActivity) waitForMonitorWithTimeout(monitor, scaled(5000));
        removeMonitor(monitor);
        require(cover != null, "Opaque cover did not launch");
        return cover;
    }

    private void renderUi() throws Exception {
        boolean large = "true".equals(options.getString("largeFont"));
        Locale savedLocale = Locale.getDefault();
        LocaleList savedLocales = LocaleList.getDefault();
        try {
        // "he" deliberately keeps an English process default while the Activity
        // context is Hebrew, as with a per-app language selection. "he-system"
        // additionally proves the matching Hebrew process/context configuration.
        for (String variant : new String[]{"en", "he", "he-system"}) {
            String language = variant.startsWith("he") ? "he" : "en";
            Locale processLocale = "he-system".equals(variant) ? new Locale("he") : Locale.ENGLISH;
            for (boolean dark : new boolean[]{false, true}) {
                for (String scene : new String[]{"inbox", "profile", "settings", "feed"}) {
                    main(() -> {
                        SmokeUiActivity.processLocale = processLocale;
                        SmokeUiActivity.locale = new Locale(language);
                        SmokeUiActivity.dark = dark;
                        SmokeUiActivity.fontScale = large ? 1.3f : 1f;
                        return null;
                    });
                    Intent intent = intent(SmokeUiActivity.class).putExtra("scene", scene);
                    SmokeUiActivity ui = (SmokeUiActivity) startActivitySync(intent);
                    waitForIdleSync();
                    SystemClock.sleep(450);
                    require(main(() -> CabessaUi.colors(ui).dark == dark), "Test shell theme differs from requested palette");
                    main(() -> {
                        require(Locale.getDefault().getLanguage().equals(processLocale.getLanguage()),
                                "Test process locale differs from requested locale scenario: "
                                        + Locale.getDefault().toLanguageTag() + " != " + processLocale.toLanguageTag());
                        int expected = "he".equals(language) ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR;
                        ViewGroup content = (ViewGroup) ui.findViewById(android.R.id.content);
                        ViewGroup root = (ViewGroup) content.getChildAt(0);
                        require(root.getLayoutDirection() == expected, "Actual root layout direction differs from locale");
                        if ("inbox".equals(scene) || "profile".equals(scene)) {
                            require(root.getChildAt(1).getLayoutDirection() == expected,
                                    "Actual production control container has incorrect RTL/LTR direction");
                        }
                        if ("settings".equals(scene)) {
                            Field open = Settings.class.getDeclaredField("openDialog");
                            open.setAccessible(true);
                            android.app.Dialog dialog = (android.app.Dialog) ((java.lang.ref.WeakReference<?>) open.get(null)).get();
                            require(dialog != null && dialog.isShowing(), "Production settings dialog did not appear");
                            ViewGroup dialogContent = (ViewGroup) dialog.findViewById(android.R.id.content);
                            require(dialogContent.getChildAt(0).getLayoutDirection() == expected,
                                    "Actual production settings page has incorrect RTL/LTR direction");
                        }
                        if ("feed".equals(scene)) {
                            require(ui.contentDialog!=null&&ui.contentDialog.isShowing(),"Production content dialog did not appear");
                            ViewGroup dialogContent=(ViewGroup)ui.contentDialog.findViewById(android.R.id.content);
                            require(dialogContent.getChildAt(0).getLayoutDirection()==expected,"Content controls have incorrect RTL/LTR direction");
                            java.util.List<Boolean> actual=new java.util.ArrayList<>();
                            collectContentChoices(dialogContent,actual);
                            require(actual.equals(java.util.Arrays.asList(true,false,false,false,true,false,true,true,true)),
                                    "Feed / Story / Both controls differ from the three synthetic saved choices: "+actual);
                            require(((View)field(ui.contentScreen,"optionsPanel")).getVisibility()==View.GONE,
                                    "Secondary options crowd the initial account list");
                            require(fullyVisibleContentChoices(dialogContent)>0,
                                    "Compact screen shows no complete account choice before scrolling");
                            checkTargets(dialogContent);
                        }
                        return null;
                    });
                    if ("inbox".equals(scene)) main(() -> { checkTargets(ui.getWindow().getDecorView()); return null; });
                    checkAccessibleTargets(ui.getResources().getDisplayMetrics().density);
                    screenshot(scene + "-" + variant + "-" + (dark ? "dark" : "light"));
                    if ("feed".equals(scene)) {
                        View card=main(()->{
                            View content=ui.contentDialog.findViewById(android.R.id.content);
                            View first=firstContentChoice(content);
                            require(first!=null,"No actual content choice available for scrolled render");
                            View accountCard=(View)first.getParent().getParent();
                            accountCard.requestRectangleOnScreen(new Rect(0,0,accountCard.getWidth(),accountCard.getHeight()),true);
                            return accountCard;
                        });
                        await("all three content choices visible after scroll",3000,
                                ()->fullyVisibleContentChoices(card)==3);
                        awaitCommittedFrame(card);
                        checkAccessibleTargets(ui.getResources().getDisplayMetrics().density);
                        screenshotContentChoices("feed-choices-"+variant+"-"+(dark?"dark":"light"),card);
                        exerciseContentOptions(ui,variant,dark);
                    }
                    if ("settings".equals(scene) || "feed".equals(scene)) {
                        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                        waitForIdleSync();
                    }
                    main(() -> { ui.finish(); return null; });
                    waitForIdleSync();
                }
                exerciseFollowerScreen(variant,dark);
            }
        }
        try (LocalDataSmoke local = new LocalDataSmoke(this, checks)) { local.renderUi(large); }
        } finally {
            main(() -> {
                LocaleList.setDefault(savedLocales);
                Locale.setDefault(savedLocale);
                return null;
            });
        }
    }

    private Button followerAction(Object screen,String label) throws Exception {
        ViewGroup rows=(ViewGroup)field(screen,"rows");
        require(rows.getChildCount()==1,"Expected one unprotected review row, found "+rows.getChildCount());
        ViewGroup row=(ViewGroup)rows.getChildAt(0);
        View last=row.getChildAt(row.getChildCount()-1);
        require(last instanceof Button,"Missing actual account action button");
        Button button=(Button)last;
        require(label.contentEquals(button.getText()),"Wrong account action: "+button.getText());
        return button;
    }
    private void relationshipClick(Object screen,String key) throws Exception {
        View button=(View)field(screen,key);
        require(button.isEnabled()&&button.isShown(),"Unavailable fixture control: "+key);
        require(button.performClick(),"Fixture control did not dispatch: "+key);
    }
    private void exerciseFollowerScreen(String variant,boolean dark) throws Exception {
        String name="followers-"+variant+"-"+(dark?"dark":"light");
        SmokeUiActivity ui=(SmokeUiActivity)startActivitySync(intent(SmokeUiActivity.class).putExtra("scene","local-source"));
        Object screen=main(()->{
            SmokeRelationshipBridge.reset(ui.session);
            require(RelationshipExclusions.set(ui,"100","102","keep_friend",true),"Could not seed protected fixture");
            Class<?> type=Class.forName("com.feurstagram.extension.FollowerManagement$Screen");
            java.lang.reflect.Constructor<?> ctor=type.getDeclaredConstructor(Activity.class);
            ctor.setAccessible(true);Object s=ctor.newInstance(ui);
            java.lang.reflect.Method show=type.getDeclaredMethod("show");show.setAccessible(true);show.invoke(s);
            return s;
        });
        android.app.Dialog dialog=main(()->(android.app.Dialog)field(screen,"dialog"));
        try{
            waitForIdleSync();
            main(()->{
                require(dialog.isShowing(),"Follower screen did not appear");
                require(SmokeRelationshipBridge.pending==null&&SmokeRelationshipBridge.lists==0,"Opening screen starts requests");
                require(((View)field(screen,"toolsPanel")).getVisibility()==View.GONE,"Secondary controls crowd initial screen");
                ViewGroup content=(ViewGroup)dialog.findViewById(android.R.id.content);
                int expected=variant.startsWith("he")?View.LAYOUT_DIRECTION_RTL:View.LAYOUT_DIRECTION_LTR;
                require(content.getChildAt(0).getLayoutDirection()==expected,"Wrong follower screen direction");
                relationshipClick(screen,"scan");
                require(SmokeRelationshipBridge.waiting(SmokeRelationshipBridge.Kind.FOLLOWING,null,null),"First request not following directory");
                SmokeRelationshipBridge.deliver(SmokeRelationshipBridge.Kind.FOLLOWING);
                return null;
            });
            await("following continuation",4000,()->SmokeRelationshipBridge.waiting(SmokeRelationshipBridge.Kind.FOLLOWING,"fixture_next",null));
            main(()->{
                require(((ViewGroup)field(screen,"rows")).getChildCount()==0,"Partial directory exposed false negatives");
                SmokeRelationshipBridge.deliver(SmokeRelationshipBridge.Kind.FOLLOWING);return null;
            });
            await("followers first page",4000,()->SmokeRelationshipBridge.waiting(SmokeRelationshipBridge.Kind.FOLLOWERS,null,null));
            main(()->{
                require(((ViewGroup)field(screen,"rows")).getChildCount()==0,"Following-only results exposed");
                SmokeRelationshipBridge.deliver(SmokeRelationshipBridge.Kind.FOLLOWERS);return null;
            });
            await("both directory results",4000,()->((ViewGroup)field(screen,"rows")).getChildCount()==1);
            String verify=Settings.label(ui,"Verify","אמת"),remove=Settings.label(ui,"Unfollow","הסר מעקב");
            main(()->{
                require(SmokeRelationshipBridge.lists==3,"Unexpected directory scan count");
                require(SmokeRelationshipBridge.writes==0,"Scan wrote a relationship");
                relationshipClick(screen,"toolsToggle");relationshipClick(screen,"protectedFilter");
                require(((ViewGroup)field(screen,"rows")).getChildCount()==2,"Protected filter did not reveal the kept account");
                relationshipClick(screen,"protectedFilter");relationshipClick(screen,"toolsToggle");
                require(((ViewGroup)field(screen,"rows")).getChildCount()==1,"Protected account was not hidden");
                ((android.widget.EditText)field(screen,"search")).setText("no_matching_user");
                require(((ViewGroup)field(screen,"rows")).getChildCount()==0,"Search mismatch");
                ((android.widget.EditText)field(screen,"search")).setText("");
                return null;
            });
            View row=main(()->{
                Button action=followerAction(screen,verify);
                require(action.getContentDescription().toString().contains("@alice_review"),"Action lacks account-specific accessible label");
                View parent=(View)action.getParent();
                parent.requestRectangleOnScreen(new Rect(0,0,parent.getWidth(),parent.getHeight()),true);
                return parent;
            });
            awaitCommittedFrame(row);
            main(()->{checkTargets((View)field(screen,"rows"));return null;});
            screenshot(name+"-review");
            main(()->{
                require(followerAction(screen,verify).performClick(),"Verification did not dispatch");
                require(SmokeRelationshipBridge.waiting(SmokeRelationshipBridge.Kind.STATUS,null,"101"),"Wrong individual verification target");
                SmokeRelationshipBridge.deliver(SmokeRelationshipBridge.Kind.STATUS);return null;
            });
            await("verified account button",4000,()->{
                ViewGroup rows=(ViewGroup)field(screen,"rows");
                if(rows.getChildCount()!=1)return false;
                ViewGroup item=(ViewGroup)rows.getChildAt(0);
                return remove.contentEquals(((Button)item.getChildAt(item.getChildCount()-1)).getText());
            });
            row=main(()->{
                Button action=followerAction(screen,remove);View parent=(View)action.getParent();
                parent.requestRectangleOnScreen(new Rect(0,0,parent.getWidth(),parent.getHeight()),true);return parent;
            });
            awaitCommittedFrame(row);
            screenshot(name+"-verified");
            main(()->{followerAction(screen,remove).performClick();return null;});
            await("confirmation dialog",3000,()->{
                AlertDialog confirm=(AlertDialog)field(screen,"pendingConfirmation");return confirm!=null&&confirm.isShowing();
            });
            screenshot(name+"-confirm");
            main(()->{
                require(SmokeRelationshipBridge.writes==0&&SmokeRelationshipBridge.pending==null,"Confirmation opened with side effects");
                AlertDialog confirm=(AlertDialog)field(screen,"pendingConfirmation");
                confirm.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();return null;
            });
            await("confirmation cancelled",3000,()->field(screen,"pendingConfirmation")==null);
            main(()->{
                require(SmokeRelationshipBridge.writes==0&&SmokeRelationshipBridge.pending==null,"Cancelled dialog changed account");
                followerAction(screen,remove).performClick();return null;
            });
            await("second confirmation",3000,()->{
                AlertDialog confirm=(AlertDialog)field(screen,"pendingConfirmation");return confirm!=null&&confirm.isShowing();
            });
            main(()->{
                ((AlertDialog)field(screen,"pendingConfirmation")).getButton(AlertDialog.BUTTON_POSITIVE).performClick();return null;
            });
            await("fresh pre-write check",4000,()->SmokeRelationshipBridge.waiting(SmokeRelationshipBridge.Kind.STATUS,null,"101"));
            main(()->{
                require(SmokeRelationshipBridge.writes==0,"Write preceded the fresh check");
                SmokeRelationshipBridge.deliver(SmokeRelationshipBridge.Kind.STATUS);return null;
            });
            await("one confirmed write",4000,()->SmokeRelationshipBridge.waiting(SmokeRelationshipBridge.Kind.WRITE,null,"101"));
            main(()->{
                require(SmokeRelationshipBridge.writes==1,"Unexpected number of writes");
                SmokeRelationshipBridge.deliver(SmokeRelationshipBridge.Kind.WRITE);return null;
            });
            await("independent readback",4000,()->SmokeRelationshipBridge.waiting(SmokeRelationshipBridge.Kind.STATUS,null,"101"));
            main(()->{
                require(((ViewGroup)field(screen,"rows")).getChildCount()==1,"Removed row before readback");
                SmokeRelationshipBridge.deliver(SmokeRelationshipBridge.Kind.STATUS);return null;
            });
            await("verified removal",4000,()->((ViewGroup)field(screen,"rows")).getChildCount()==0);
            main(()->{
                require(SmokeRelationshipBridge.writes==1&&SmokeRelationshipBridge.reads==3,"Unexpected read/write counts");
                require(SmokeRelationshipBridge.contains(SmokeRelationshipBridge.outgoing,"102"),"Protected account was removed");
                require(((android.widget.TextView)field(screen,"verification")).getText().toString().contains("@alice_review"),"Missing account-specific result");
                ((Settings.Page)field(screen,"page")).scroll.scrollTo(0,0);
                return null;
            });
            screenshot(name+"-removed");
            checks.add("followers_"+variant+"_"+(dark?"dark":"light")+"_synthetic_transaction");
        }finally{
            main(()->{dialog.dismiss();SmokeRelationshipBridge.clear();ui.finish();return null;});
            waitForIdleSync();
        }
    }

    private void exerciseContentOptions(SmokeUiActivity ui,String variant,boolean dark) throws Exception {
        Object screen=ui.contentScreen;
        main(()->{
            ((Button)field(screen,"hiddenMode")).performClick();
            ((android.widget.EditText)field(screen,"search")).setText("second");
            java.util.List<Boolean> actual=new java.util.ArrayList<>();
            collectContentChoices((View)field(screen,"rows"),actual);
            require(actual.equals(java.util.Arrays.asList(false,true,false)),
                    "Hidden-tab search changed the Story-only choice or kept unrelated accounts");
            ((android.widget.EditText)field(screen,"search")).setText("");
            ((Button)field(screen,"followingMode")).performClick();
            ((ImageButton)field(screen,"optionsButton")).performClick();
            require(((View)field(screen,"optionsPanel")).getVisibility()==View.VISIBLE,
                    "Feed options did not open");
            require(((ImageButton)field(screen,"optionsButton")).isSelected(),"Open options are not selected");
            return null;
        });
        View optionsPanel=main(()->(View)field(screen,"optionsPanel"));
        awaitCommittedFrame(optionsPanel);
        checkAccessibleTargets(ui.getResources().getDisplayMetrics().density);
        screenshot("feed-options-"+variant+"-"+(dark?"dark":"light"));
        main(()->{
            ((Button)field(screen,"viewedFilter")).performClick();
            FollowingAccountLoader loader=(FollowingAccountLoader)field(screen,"loader");
            require(FeedPostState.snapshot(ui,loader.owner).hideViewed,"Viewed filter action was not saved");
            ((ImageButton)field(screen,"optionsButton")).performClick();
            require(((View)field(screen,"optionsPanel")).getVisibility()==View.GONE,
                    "Feed options did not collapse");
            require(((View)field(screen,"notice")).getVisibility()==View.VISIBLE
                    &&((android.widget.TextView)field(screen,"notice")).length()>0,
                    "Collapsing options hid the active viewed-filter notice");
            java.util.List<Boolean> actual=new java.util.ArrayList<>();
            collectContentChoices((View)field(screen,"rows"),actual);
            require(actual.equals(java.util.Arrays.asList(true,false,false,false,true,false,true,true,true)),
                    "Search or feed options mutated the three saved content choices");
            return null;
        });
        // The saved-filter action intentionally emits a short production Toast.
        // Let it expire before changing locale/theme and capturing another screen;
        // otherwise the previous scene's message obscures unrelated UI evidence.
        SystemClock.sleep(4000);
        waitForIdleSync();
    }

    private void checkTargets(View view) {
        if ((view instanceof Button || view instanceof ImageButton) && view.isShown()) {
            int min = Math.round(48 * view.getResources().getDisplayMetrics().density);
            require(view.getHeight() >= min - 1, "Button target height below48dp: " + view.getHeight());
            require(view.getWidth() >= min - 1, "Button target width below48dp: " + view.getWidth());
            if (view instanceof Button) {
                android.text.Layout layout = ((Button) view).getLayout();
                if (layout != null) for (int i = 0; i < layout.getLineCount(); i++) require(layout.getEllipsisCount(i) == 0, "Clipped button label");
            }
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) checkTargets(((ViewGroup) view).getChildAt(i));
    }

    private void collectContentChoices(View view,java.util.List<Boolean> choices) {
        if(view instanceof android.widget.CheckBox)choices.add(((android.widget.CheckBox)view).isChecked());
        if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)
            collectContentChoices(((ViewGroup)view).getChildAt(i),choices);
    }

    private View firstContentChoice(View view) {
        if(view instanceof android.widget.CheckBox)return view;
        if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++) {
            View found=firstContentChoice(((ViewGroup)view).getChildAt(i));
            if(found!=null)return found;
        }
        return null;
    }

    private int fullyVisibleContentChoices(View view) {
        int count=0;
        if(view instanceof android.widget.CheckBox) {
            Rect visible=new Rect();
            if(view.getGlobalVisibleRect(visible)&&visible.width()>=view.getWidth()
                    &&visible.height()>=view.getHeight())count++;
        }
        if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)
            count+=fullyVisibleContentChoices(((ViewGroup)view).getChildAt(i));
        return count;
    }

    void awaitCommittedFrame(View view) throws Exception {
        // The test runtime is API 35. Frame submission is stronger than main
        // queue idleness, but actual screenshot pixels must still be verified.
        CountDownLatch frame=new CountDownLatch(1);
        Runnable committed=frame::countDown;
        View root=main(()->{
            View decor=view.getRootView();
            require(decor.isHardwareAccelerated(),"Expected hardware-rendered test window");
            decor.getViewTreeObserver().registerFrameCommitCallback(committed);
            decor.invalidate();
            return decor;
        });
        if(!frame.await(scaled(3000),TimeUnit.MILLISECONDS)) {
            main(()->{root.getViewTreeObserver().unregisterFrameCommitCallback(committed);return null;});
            throw new AssertionError("Scrolled content frame did not commit in time");
        }
        waitForIdleSync();
    }

    private void screenshotContentChoices(String name,View card) throws Exception {
        Rect indicator=main(()->{
            android.widget.CheckBox first=(android.widget.CheckBox)firstContentChoice(card);
            require(first!=null&&first.isChecked(),"Expected checked Feed fixture control");
            android.graphics.drawable.Drawable drawable=first.getButtonDrawable();
            require(drawable!=null,"Missing checkbox indicator drawable");
            Rect bounds=new Rect(drawable.getBounds());
            int[] location=new int[2];first.getLocationOnScreen(location);
            bounds.offset(location[0],location[1]);
            require(!bounds.isEmpty(),"Checkbox indicator has no rendered bounds");
            return bounds;
        });
        int expected=main(()->CabessaUi.colors(card.getContext()).primary);
        long deadline=SystemClock.uptimeMillis()+scaled(3000);
        while(SystemClock.uptimeMillis()<deadline) {
            Bitmap bitmap=getUiAutomation().takeScreenshot();
            if(bitmap!=null) {
                if(containsCheckedIndicator(bitmap,indicator,expected)) {
                    saveScreenshot(name,bitmap);
                    return;
                }
                bitmap.recycle();
            }
            SystemClock.sleep(75);
        }
        throw new AssertionError("Compositor did not show the checked content indicator at "+indicator);
    }

    private boolean containsCheckedIndicator(Bitmap bitmap,Rect box,int color) {
        if(box.left<0||box.top<0||box.right>bitmap.getWidth()||box.bottom>bitmap.getHeight())return false;
        int matches=0;
        for(int y=box.top;y<box.bottom;y++)for(int x=box.left;x<box.right;x++) {
            int pixel=bitmap.getPixel(x,y);
            if(Math.abs(android.graphics.Color.red(pixel)-android.graphics.Color.red(color))<=12
                    &&Math.abs(android.graphics.Color.green(pixel)-android.graphics.Color.green(color))<=12
                    &&Math.abs(android.graphics.Color.blue(pixel)-android.graphics.Color.blue(color))<=12)matches++;
        }
        // Probe only the actual checked indicator, never a whole row or another
        // blue control. Retain this exact accepted bitmap as visual evidence.
        return matches>=Math.max(4,box.width()*box.height()/5);
    }

    void checkAccessibleTargets(float density) {
        android.app.UiAutomation automation = getUiAutomation();
        AccessibilityNodeInfo root = null;
        long deadline = SystemClock.uptimeMillis() + scaled(3000);
        while (SystemClock.uptimeMillis() < deadline) {
            root = automation.getRootInActiveWindow();
            if (root != null && getTargetContext().getPackageName().equals(String.valueOf(root.getPackageName()))) break;
            if (root != null) root.recycle();
            root = null;
            SystemClock.sleep(50);
        }
        require(root != null, "No active accessibility hierarchy for actual UI render");
        try {
            require(checkAccessibleNode(root, Math.round(48 * density)) > 0, "Requested UI did not expose any button or switch");
        } finally { root.recycle(); }
    }

    private int checkAccessibleNode(AccessibilityNodeInfo node, int minimum) {
        int found = 0;
        String type = String.valueOf(node.getClassName());
        if (node.isVisibleToUser() && ("android.widget.Button".equals(type)
                || "android.widget.ImageButton".equals(type) || "android.widget.Switch".equals(type)
                || "android.widget.CheckBox".equals(type))) {
            Rect box = new Rect();
            node.getBoundsInParent(box);
            require(box.height() >= minimum - 1, "Accessible control target shorter than48dp: " + node.getText() + ": " + box);
            require(box.width() >= minimum - 1, "Accessible control target narrower than48dp: " + node.getText() + ": " + box);
            found++;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) found += checkAccessibleNode(child, minimum);
        }
        return found;
    }

    void screenshot(String name) throws Exception {
        waitForIdleSync();
        Bitmap bitmap = getUiAutomation().takeScreenshot();
        require(bitmap != null, "Framework screenshot unavailable");
        saveScreenshot(name,bitmap);
    }

    private void saveScreenshot(String name,Bitmap bitmap) throws Exception {
        String filename = name + (suffix.isEmpty() ? "" : "-" + suffix) + ".png";
        try (FileOutputStream stream = new FileOutputStream(new File(output, filename))) {
            require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream), "Screenshot encoding failed");
        } finally { bitmap.recycle(); }
        screenshots.add(filename);
    }

    private Intent intent(Class<? extends Activity> type) { return new Intent(getTargetContext(), type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); }
    static Object field(Object instance, String name) throws Exception { Field field = instance.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(instance); }
    private static boolean playing(SingleReelActivity activity) throws Exception { MediaPlayer mp = (MediaPlayer) field(activity, "player"); return mp != null && (Boolean) field(activity, "prepared") && mp.isPlaying(); }
    private static boolean hasFixtureFrame(SingleReelActivity activity) throws Exception {
        android.view.TextureView texture = (android.view.TextureView) field(activity,"texture");
        if (!texture.isAvailable()) return false;
        Bitmap bitmap = texture.getBitmap(3,3);
        if (bitmap == null) return false;
        try {
            int pixel = bitmap.getPixel(1,1);
            int red = android.graphics.Color.red(pixel), blue = android.graphics.Color.blue(pixel);
            return red >= 30 && blue >= 60 && blue > red + 15;
        } finally { bitmap.recycle(); }
    }
    private String viewerSnapshot() {
        JSONObject diagnostic = new JSONObject();
        try {
            Field active = SingleReelPlayer.class.getDeclaredField("active");
            active.setAccessible(true);
            SingleReelActivity viewer = (SingleReelActivity) ((java.lang.ref.WeakReference<?>) active.get(null)).get();
            diagnostic.put("active",viewer != null);
            if (viewer != null) {
                diagnostic.put("finishing",viewer.isFinishing());
                diagnostic.put("destroyed",viewer.isDestroyed());
                diagnostic.put("windowFocus",viewer.hasWindowFocus());
                for (String key : new String[]{"prepared","restoringPosition","failed","finished","lookupPending","lookupStarted","savedPosition"}) {
                    diagnostic.put(key,field(viewer,key));
                }
                diagnostic.put("hasSource",field(viewer,"source") != null);
                android.view.TextureView texture = (android.view.TextureView)field(viewer,"texture");
                diagnostic.put("textureAvailable",texture != null && texture.isAvailable());
                diagnostic.put("textureWidth",texture == null ? 0 : texture.getWidth());
                diagnostic.put("textureHeight",texture == null ? 0 : texture.getHeight());
                Object policy = field(viewer,"state");
                JSONObject state = new JSONObject();
                for (String key : new String[]{"sourceStopped","resumed","focused","prepared","wantsPlayback","failed","closed"}) state.put(key,field(policy,key));
                diagnostic.put("state",state);
                MediaPlayer mp = (MediaPlayer)field(viewer,"player");
                diagnostic.put("playerNull",mp == null);
                if (mp != null) {
                    try { diagnostic.put("position",mp.getCurrentPosition()); diagnostic.put("playing",mp.isPlaying()); diagnostic.put("duration",mp.getDuration()); }
                    catch (IllegalStateException error) { diagnostic.put("mediaError",error.toString()); }
                }
                diagnostic.put("status",String.valueOf(((android.widget.TextView)field(viewer,"status")).getText()));
            }
            diagnostic.put("sourceStopped",SmokeHostActivity.stopped);
            diagnostic.put("sourceResumed",SmokeHostActivity.resumed);
        } catch (Exception error) {
            try { diagnostic.put("snapshotError",error.toString()); } catch (Exception ignored) {}
        }
        return diagnostic.toString();
    }
    interface Condition { boolean ready() throws Exception; }
    void await(String label, long timeout, Condition condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + scaled(timeout);
        while (SystemClock.uptimeMillis() < deadline) { if (main(condition::ready)) return; SystemClock.sleep(35); }
        throw new AssertionError("Timed out: " + label + "; viewer=" + main(this::viewerSnapshot));
    }
    long scaled(long milliseconds) { return milliseconds * timeoutScale; }
    <T> T main(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> { try { result.set(action.call()); } catch (Throwable caught) { error.set(caught); } });
        if (error.get() != null) throw new Exception("Main-thread test assertion", error.get());
        return result.get();
    }
    static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static String trace(Throwable error) { StringWriter writer = new StringWriter(); error.printStackTrace(new PrintWriter(writer)); return writer.toString(); }
}
