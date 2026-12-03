package com.feurstagram.extension;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Rect;
import android.os.LocaleList;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Actual Android windows, Activity results, ContentResolver descriptors and production
 * tools. Only the native identity bridge and the two-document picker/provider are synthetic.
 * Same-UID URI grants do not prove vendor picker compatibility or cross-UID permission behavior.
 */
final class LocalDataSmoke implements AutoCloseable {
    private final SmokeInstrumentation h;
    private final List<String> checks;
    private final Instrumentation.ActivityMonitor redirect;

    LocalDataSmoke(SmokeInstrumentation harness, List<String> checks) {
        h = harness;
        this.checks = checks;
        // Instrumentation sees the production ACTION_OPEN/CREATE_DOCUMENT Intent.
        // Preserve its action/category/options and route only its destination to
        // the private fixture. Android still delivers the real Activity result.
        redirect = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                if (Intent.ACTION_OPEN_DOCUMENT.equals(intent.getAction())
                        || Intent.ACTION_CREATE_DOCUMENT.equals(intent.getAction())) {
                    SmokeInstrumentation.require("application/json".equals(intent.getType())
                            && intent.hasCategory(Intent.CATEGORY_OPENABLE)
                            && intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false),
                            "Production local picker contract changed");
                    intent.setClass(h.getTargetContext(), SmokeDocumentPickerActivity.class);
                }
                return null;
            }
        };
        h.addMonitor(redirect);
    }
    @Override public void close() { h.removeMonitor(redirect); }

    void exercise() throws Exception {
        configure("en", false, false);
        SmokeUiActivity source = source();
        try {
            seed(source);
            ScopedContentMutes.Snapshot baseline = snapshot(source);
            LocalDataActivity export = open(source, LocalDataActivity.CONTENT);
            click(export, "Export choices", "ייצוא בחירות");
            waitText(export, "Review backup", "סקירת הגיבוי");
            byte[] reviewed = h.main(() -> ((byte[]) SmokeInstrumentation.field(export, "exportBytes")).clone());
            int writes = SmokeDocumentProvider.writes.get();
            SmokeDocumentPickerActivity picker = pick(export, "Save file", "שמירת קובץ");
            h.main(() -> { picker.respond(Activity.RESULT_OK, SmokeDocumentProvider.uri(true)); return null; });
            waitText(export, "File saved", "הקובץ נשמר");
            SmokeInstrumentation.require(Arrays.equals(reviewed, Files.readAllBytes(SmokeDocumentProvider.file(source, true).toPath())),
                    "Saved export bytes differ from the reviewed snapshot");
            SmokeInstrumentation.require(SmokeDocumentProvider.writes.get() == writes + 1, "Expected one real provider export write");
            unchanged(source, baseline);
            checks.add("local_export_writes_exact_reviewed_bytes_after_real_activity_result");
            close(export, source);

            LocalDataActivity restore = open(source, LocalDataActivity.CONTENT);
            importPreview(restore, incoming("100"));
            unchanged(source, baseline);
            h.main(() -> {
                TextView removed = containing(root(restore), "Account ID: 456");
                SmokeInstrumentation.require(removed != null && removed.getText().toString().contains("Stories: Show again")
                        && text(root(restore), "@second_profile", "@second_profile") != null,
                        "Import review omitted a baseline-only account that will become visible");
                TextView renamed = containing(root(restore), "Account ID: 123");
                SmokeInstrumentation.require(renamed != null && renamed.getText().toString().contains("@example_profile → @updated_profile"),
                        "Import review omitted a stored handle rename");
                TextView perChannel = containing(root(restore), "Account ID: 999");
                SmokeInstrumentation.require(perChannel != null && unisolated(perChannel.getText().toString()).contains("Story handle: @story_label"),
                        "Import review hid a differing per-channel handle");
                return null;
            });
            SmokeInstrumentation.require(h.main(() -> SmokeInstrumentation.field(restore, "preview") != null),
                    "Valid import did not produce a reviewable preview");
            click(restore, "Apply import", "אישור ייבוא");
            waitText(restore, "Your Feed and Story choices were imported.", "בחירות הפיד והסטורי יובאו בהצלחה.");
            ContentPreferencesBackup.Document applied = ContentPreferencesBackup.parse(incoming("100"));
            SmokeInstrumentation.require(snapshot(source).feed.equals(applied.feed) && snapshot(source).stories.equals(applied.stories),
                    "Explicit import did not replace both maps exactly");
            otherOwnerUnchanged(source);
            checks.add("local_import_reads_then_previews_without_writing_until_explicit_apply");
            close(restore, source);

            seed(source);
            LocalDataActivity mismatch = open(source, LocalDataActivity.CONTENT);
            supplyInput(incoming("200"));
            SmokeDocumentPickerActivity foreign = pick(mismatch, "Import choices", "ייבוא בחירות");
            h.main(() -> { foreign.respond(Activity.RESULT_OK, SmokeDocumentProvider.uri(false)); return null; });
            waitText(mismatch, "This backup belongs to a different account. Switch accounts and open the tools again.",
                    "הגיבוי שייך לחשבון אחר. יש לעבור לחשבון המתאים ולפתוח שוב את הכלים.");
            SmokeInstrumentation.require(h.main(() -> SmokeInstrumentation.field(mismatch, "preview") == null), "Different-owner preview remained actionable");
            unchanged(source, baseline);otherOwnerUnchanged(source);
            checks.add("local_import_rejects_a_different_owner_after_real_provider_read");
            close(mismatch, source);

            LocalDataActivity replaced = open(source, LocalDataActivity.CONTENT);
            supplyInput(incoming("100"));
            SmokeDocumentPickerActivity pending = pick(replaced, "Import choices", "ייבוא בחירות");
            int reads = SmokeDocumentProvider.reads.get();
            h.main(() -> { source.session = new SmokeNativeBridge.Session("100");
                pending.respond(Activity.RESULT_OK, SmokeDocumentProvider.uri(false)); return null; });
            h.await("replacement identity revokes pending local picker", 5000, () -> replaced.isFinishing() || replaced.isDestroyed());
            h.await("replacement picker returns original source", 5000, source::hasWindowFocus);
            SmokeInstrumentation.require(SmokeDocumentProvider.reads.get() == reads, "Stale picker result reached provider IO");
            unchanged(source, baseline);
            checks.add("local_pending_picker_rejects_same_owner_replacement_session_before_io");

            LocalDataActivity stale = open(source, LocalDataActivity.CONTENT);
            importPreview(stale, incoming("100"));
            h.main(() -> { SmokeInstrumentation.require(ScopedContentMutes.set(source, "100", "888", "later_choice", ScopedContentMutes.Target.STORY, true), "Could not seed concurrent preference change"); return null; });
            ScopedContentMutes.Snapshot changed = snapshot(source);
            click(stale, "Apply import", "אישור ייבוא");
            waitText(stale, "Your choices changed after the preview. Open the backup again to review the new differences.",
                    "הבחירות השתנו מאז הסקירה. יש לפתוח שוב את הגיבוי כדי לבדוק את ההבדלים המעודכנים.");
            unchanged(source, changed);
            checks.add("local_import_refuses_stale_preview_without_losing_new_local_choice");
            close(stale, source);

            seed(source);
            LocalDataActivity cancelled = open(source, LocalDataActivity.CONTENT);
            int beforeCancelReads = SmokeDocumentProvider.reads.get();
            SmokeDocumentPickerActivity cancellation = pick(cancelled, "Import choices", "ייבוא בחירות");
            h.main(() -> { cancellation.respond(Activity.RESULT_CANCELED, null); return null; });
            h.await("cancelled picker restores focused home", 5000, cancelled::hasWindowFocus);
            SmokeInstrumentation.require(h.main(() -> SmokeInstrumentation.field(cancelled, "preview") == null
                    && (Integer) SmokeInstrumentation.field(cancelled, "pickerRequest") == 0), "Cancelled picker retained an import");
            SmokeInstrumentation.require(SmokeDocumentProvider.reads.get() == beforeCancelReads, "Cancelled picker read a document");
            unchanged(source, baseline);
            checks.add("local_picker_cancellation_performs_no_io_or_preference_change");
            close(cancelled, source);

            LocalDataActivity background = open(source, LocalDataActivity.CONTENT);
            importPreview(background, incoming("100"));
            View oldApply = h.main(() -> clickable(text(root(background), "Apply import", "אישור ייבוא")));
            SmokeCoverActivity cover = cover(background);
            h.await("covered import preview cleared", 5000, () -> SmokeInstrumentation.field(background, "preview") == null);
            h.main(() -> { cover.finish(); return null; });
            waitText(background, "Content backup", "גיבוי בחירות התוכן");
            importPreview(background, incoming("100"));
            Object freshPreview = h.main(() -> SmokeInstrumentation.field(background, "preview"));
            h.main(() -> { SmokeInstrumentation.require(oldApply.performClick(), "Retained stale Apply callback was not delivered"); return null; });
            h.waitForIdleSync();
            SmokeInstrumentation.require(h.main(() -> SmokeInstrumentation.field(background, "preview") == freshPreview),
                    "Stale Apply button acted on a fresh preview");
            unchanged(source, baseline);
            View recreationApply = h.main(() -> clickable(text(root(background), "Apply import", "אישור ייבוא")));
            h.main(() -> { background.recreate(); return null; });
            h.await("local tools recreation closes unrecoverable lease", 5000, source::hasWindowFocus);
            h.main(() -> { SmokeInstrumentation.require(recreationApply.performClick(), "Recreated stale Apply callback was not delivered"); return null; });
            unchanged(source, baseline);
            LocalDataActivity interrupted = open(source, LocalDataActivity.CONTENT);
            click(interrupted, "Export choices", "ייצוא בחירות");
            java.util.concurrent.CountDownLatch writeGate = new java.util.concurrent.CountDownLatch(1);
            SmokeDocumentProvider.writeGate = writeGate;
            SmokeDocumentProvider.writeEntered = new java.util.concurrent.CountDownLatch(1);
            try {
                SmokeDocumentPickerActivity heldSave = pick(interrupted, "Save file", "שמירת קובץ");
                h.main(() -> { heldSave.respond(Activity.RESULT_OK, SmokeDocumentProvider.uri(true)); return null; });
                h.await("provider write is pending off main thread", 5000,
                        () -> SmokeDocumentProvider.writeEntered.getCount() == 0 && SmokeInstrumentation.field(interrupted, "io") != null);
                SmokeCoverActivity saveCover = cover(interrupted);
                h.main(() -> { saveCover.finish(); return null; });
                waitText(interrupted, "The save did not complete. The selected file may be empty or incomplete; it is not a verified backup.",
                        "השמירה לא הושלמה. הקובץ שנבחר עשוי להיות ריק או חלקי; אין להשתמש בו כגיבוי מאומת.");
                unchanged(source, baseline);
            } finally {
                writeGate.countDown();
                SmokeDocumentProvider.writeGate = null;
                SmokeDocumentProvider.writeEntered = null;
            }
            h.await("cancelled provider worker and cleanup finish", 5000, () -> {
                Field active = LocalDocumentIO.class.getDeclaredField("active"); active.setAccessible(true);
                return active.get(null) == null;
            });
            close(interrupted, source);
            checks.add("local_background_recreation_stale_buttons_and_interrupted_save_are_fail_closed");

            h.main(() -> {
                SmokeInstrumentation.require(ScopedContentMutes.set(source, "100", "9876543210987654321", "private_fixture_only", ScopedContentMutes.Target.BOTH, true), "Diagnostic secret fixture failed");
                SmokeInstrumentation.require(FeedPostState.mark(source, "100", "876543210987654321_100", true), "Diagnostic viewed fixture failed");
                return null;
            });
            LocalDataActivity diagnostics = open(source, LocalDataActivity.DIAGNOSTICS);
            String report = h.main(() -> ((LocalDiagnostics.Report) SmokeInstrumentation.field(diagnostics, "diagnostic")).text());
            SmokeInstrumentation.require(!report.contains("private_fixture_only") && !report.contains("9876543210987654321")
                    && !report.contains("876543210987654321") && !report.contains("\"owner\"") && !report.contains("\"100\""),
                    "Diagnostic report exposed seeded identities or viewed content");
            SmokeInstrumentation.require(h.main(() -> text(root(diagnostics), report, report) != null), "Full exact diagnostic preview is absent");
            SmokeDocumentPickerActivity diagnosticSave = pick(diagnostics, "Save file", "שמירת קובץ");
            h.main(() -> { diagnosticSave.respond(Activity.RESULT_OK, SmokeDocumentProvider.uri(true)); return null; });
            waitText(diagnostics, "File saved", "הקובץ נשמר");
            SmokeInstrumentation.require(report.equals(new String(Files.readAllBytes(SmokeDocumentProvider.file(source, true).toPath()), StandardCharsets.UTF_8)),
                    "Saved diagnostic differs from the full preview");
            checks.add("local_diagnostics_saved_bytes_equal_full_preview_and_exclude_seeded_identifiers");
            close(diagnostics, source);
            exerciseGuide(source);
            seed(source);
        } finally {
            h.main(() -> { if (!source.isFinishing()) source.finish(); return null; });
            h.waitForIdleSync();
        }
    }

    private void exerciseGuide(SmokeUiActivity source) throws Exception {
        h.main(() -> { SmokeInstrumentation.require(source.getSharedPreferences("cabessa_onboarding_v1", 0).edit().clear().commit(), "Could not reset isolated guide fixture"); return null; });
        h.main(() -> { Onboarding.install((android.view.ViewGroup)root(source)); return null; });
        h.waitForIdleSync();
        SmokeInstrumentation.require(h.main(() -> source.hasWindowFocus()
                && OnboardingProgress.read(source) == OnboardingProgress.UNSEEN),
                "Fresh startup opened or changed the optional guide");
        Object first = guide(source);
        Button oldPrimary = (Button) SmokeInstrumentation.field(first, "primary");
        h.main(() -> { oldPrimary.performClick(); return null; });
        SmokeInstrumentation.require(h.main(() -> (Integer) SmokeInstrumentation.field(first, "step") == 1
                && OnboardingProgress.read(source) == OnboardingProgress.UNSEEN), "Guide saved before final decision");
        SmokeCoverActivity cover = cover(source);
        Dialog oldDialog = (Dialog) SmokeInstrumentation.field(first, "dialog");
        h.await("covered guide dismissed", 5000, () -> !oldDialog.isShowing());
        h.main(() -> { cover.finish(); return null; });
        h.await("guide source refocused", 5000, source::hasWindowFocus);
        h.main(() -> { Onboarding.install((android.view.ViewGroup)root(source)); return null; });
        h.waitForIdleSync();
        SmokeInstrumentation.require(h.main(() -> source.hasWindowFocus()
                && OnboardingProgress.read(source) == OnboardingProgress.UNSEEN),
                "Interrupted manual guide reopened automatically");
        checks.add("optional_guide_is_manual_only_on_startup_and_return");
        Object fresh = guide(source);
        h.main(() -> { SmokeInstrumentation.require(oldPrimary.performClick(), "Retained old guide callback not delivered"); return null; });
        SmokeInstrumentation.require(h.main(() -> (Integer) SmokeInstrumentation.field(first, "step") == 1
                && (Integer) SmokeInstrumentation.field(fresh, "step") == 0
                && OnboardingProgress.read(source) == OnboardingProgress.UNSEEN), "Stale guide action advanced or saved");
        Button current = (Button) SmokeInstrumentation.field(fresh, "primary");
        for (int step = 0; step < 3; step++) h.main(() -> { current.performClick(); return null; });
        h.await("explicit final guide decision persisted", 3000, () -> OnboardingProgress.read(source) == OnboardingProgress.COMPLETE);
        h.await("completed guide restores focus", 3000, source::hasWindowFocus);
        checks.add("guide_progress_requires_final_decision_and_covered_stale_controls_are_revoked");
    }

    void renderUi(boolean large) throws Exception {
        // The preceding legacy content fixture saves a viewed-filter change and
        // shows a real short Toast. Let that unrelated screen's Toast expire
        // naturally before switching locales and capturing the new guide.
        android.os.SystemClock.sleep(4000L);
        for (String language : new String[]{"en", "he"}) for (boolean dark : new boolean[]{false, true}) {
            configure(language, dark, large);
            SmokeUiActivity source = source();
            String name = language + "-" + (dark ? "dark" : "light");
            try {
                seed(source);
                Object guide = guide(source);
                Settings.Page guidePage = (Settings.Page) SmokeInstrumentation.field(guide, "page");
                for (int step = 0; step < 3; step++) {
                    SmokeInstrumentation.require(h.main(() -> guidePage.root.getLayoutDirection()
                            == ("he".equals(language) ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR)), "Guide direction differs from its locale");
                    h.awaitCommittedFrame(guidePage.root);
                    if (large && step == 2) verifyGuideNoteReachable(guidePage, guide);
                    h.checkAccessibleTargets(source.getResources().getDisplayMetrics().density);
                    h.screenshot("onboarding-" + (step + 1) + "-" + name);
                    h.main(() -> { ((Button) SmokeInstrumentation.field(guide, "primary")).performClick(); return null; });
                }
                h.await("guide finished before content tools", 3000, source::hasWindowFocus);
                LocalDataActivity content = open(source, LocalDataActivity.CONTENT);
                capture(content, "backup-home-" + name, language, dark);
                click(content, "Export choices", "ייצוא בחירות");
                waitText(content, "Review backup", "סקירת הגיבוי");
                capture(content, "backup-export-" + name, language, dark);
                click(content, "Back", "חזרה");
                importPreview(content, incoming("100"));
                verifyHandleDirections(content, "he".equals(language));
                capture(content, "backup-import-" + name, language, dark);
                View restoredRow = h.main(() -> {
                    TextView detail = containing(root(content), ("he".equals(language) ? "מזהה חשבון: " : "Account ID: ") + "456");
                    SmokeInstrumentation.require(detail != null, "Removed account absent from import review");
                    View row = (View) detail.getParent().getParent();
                    row.requestRectangleOnScreen(new Rect(0, 0, row.getWidth(), row.getHeight()), true);
                    return row;
                });
                h.await("restored account review row fully visible", 3000, () -> {
                    Rect visible = new Rect();
                    return restoredRow.getGlobalVisibleRect(visible) && visible.height() >= restoredRow.getHeight() - 1;
                });
                h.awaitCommittedFrame(restoredRow);
                capture(content, "backup-import-accounts-" + name, language, dark);
                close(content, source);
                LocalDataActivity diagnostics = open(source, LocalDataActivity.DIAGNOSTICS);
                capture(diagnostics, "diagnostics-" + name, language, dark);
                View exact = h.main(() -> {
                    LocalDiagnostics.Report report = (LocalDiagnostics.Report) SmokeInstrumentation.field(diagnostics, "diagnostic");
                    View data = text(root(diagnostics), report.text(), report.text());
                    SmokeInstrumentation.require(data != null, "No exact diagnostic JSON view");
                    data.requestRectangleOnScreen(new Rect(0, Math.max(0, data.getHeight() - Settings.dp(diagnostics, 80)), data.getWidth(), data.getHeight()), true);
                    return data;
                });
                h.awaitCommittedFrame(exact);
                capture(diagnostics, "diagnostics-data-" + name, language, dark);
                close(diagnostics, source);
            } finally {
                h.main(() -> { if (!source.isFinishing()) source.finish(); return null; });
                h.waitForIdleSync();
            }
        }
        renderBrand(large);
    }

    private void verifyGuideNoteReachable(Settings.Page page, Object screen) throws Exception {
        View note = h.main(() -> {
            View last = page.content.getChildAt(page.content.getChildCount() - 1);
            SmokeInstrumentation.require(last instanceof TextView && ((TextView) last).getText().length() > 0,
                    "Guide final storage note is absent");
            last.requestRectangleOnScreen(new Rect(0, 0, last.getWidth(), last.getHeight()), true);
            return last;
        });
        h.await("guide storage note fully reachable above fixed footer", 3000, () -> {
            Rect noteBox = new Rect(), viewport = new Rect(), footer = new Rect();
            if (!note.getGlobalVisibleRect(noteBox) || !page.scroll.getGlobalVisibleRect(viewport)
                    || !page.actions.getGlobalVisibleRect(footer)) return false;
            return noteBox.height() >= note.getHeight() - 1 && noteBox.top >= viewport.top
                    && noteBox.bottom <= viewport.bottom && noteBox.bottom <= footer.top
                    && footer.height() >= page.actions.getHeight() - 1
                    && fullyVisible((View) SmokeInstrumentation.field(screen, "primary"))
                    && fullyVisible((View) SmokeInstrumentation.field(screen, "secondary"));
        });
        h.awaitCommittedFrame(note);
        h.main(() -> { page.scroll.scrollTo(0, 0); return null; });
        h.awaitCommittedFrame(page.root);
    }

    private static boolean fullyVisible(View view) {
        Rect bounds = new Rect();
        return view.getGlobalVisibleRect(bounds) && bounds.height() >= view.getHeight() - 1
                && bounds.width() >= view.getWidth() - 1;
    }

    private void verifyHandleDirections(LocalDataActivity activity, boolean hebrew) throws Exception {
        TextView rename = h.main(() -> containing(root(activity), (hebrew ? "מזהה חשבון: " : "Account ID: ") + "123"));
        TextView single = h.main(() -> containing(root(activity), (hebrew ? "מזהה חשבון: " : "Account ID: ") + "999"));
        SmokeInstrumentation.require(rename != null && single != null, "Review handle fixtures are absent");
        h.awaitCommittedFrame(root(activity));
        h.main(() -> {
            requireLtrHandle(rename, "@example_profile");
            requireLtrHandle(rename, "@updated_profile");
            requireLtrHandle(single, "@story_label");
            return null;
        });
        if (!hebrew) return;
        CharSequence renameText = h.main(rename::getText);
        try {
            // Negative control on the actual Android TextViews: remove only the
            // display isolates, reproduce the original misordered @ glyph, and
            // prove this is a layout-direction check rather than a string test.
            h.main(() -> {
                rename.setText(unisolated(renameText.toString()));
                return null;
            });
            h.awaitCommittedFrame(root(activity));
            h.main(() -> {
                SmokeInstrumentation.require(handleIsRtl(rename, "@example_profile"),
                        "Unisolated Hebrew negative control did not reproduce the original @ ordering defect");
                return null;
            });
        } finally {
            h.main(() -> { rename.setText(renameText); return null; });
            h.awaitCommittedFrame(root(activity));
        }
        h.main(() -> {
            requireLtrHandle(rename, "@example_profile");
            requireLtrHandle(rename, "@updated_profile");
            requireLtrHandle(single, "@story_label");
            return null;
        });
    }

    private static void requireLtrHandle(TextView view, String handle) {
        SmokeInstrumentation.require(!handleIsRtl(view, handle), "Leading @ escaped its LTR handle run: " + handle);
    }
    private static boolean handleIsRtl(TextView view, String handle) {
        int offset = view.getText().toString().indexOf(handle);
        android.text.Layout layout = view.getLayout();
        SmokeInstrumentation.require(offset >= 0 && layout != null
                && layout.getText().toString().equals(view.getText().toString()), "Missing current TextView handle layout");
        return layout.isRtlCharAt(offset);
    }
    private static String unisolated(String value) { return value.replace("\u2066", "").replace("\u2069", ""); }

    private void renderBrand(boolean large) throws Exception {
        configure("en", false, large);
        SmokeUiActivity source = source("branding");
        try {
            h.main(() -> {
                SmokeInstrumentation.require(source.brandingIcon instanceof android.graphics.drawable.AdaptiveIconDrawable,
                        "Application icon did not resolve the production adaptive resource");
                SmokeInstrumentation.require(((android.graphics.drawable.AdaptiveIconDrawable) source.brandingIcon).getMonochrome() != null,
                        "Application icon has no production monochrome layer on API35");
                return null;
            });
            h.awaitCommittedFrame(source.getWindow().getDecorView());
            h.screenshot("application-icon-en-light");
        } finally {
            h.main(() -> { source.finish(); return null; });
            h.waitForIdleSync();
        }
    }

    private void capture(LocalDataActivity activity, String name, String language, boolean dark) throws Exception {
        h.await("local tools capture focused", 3000, activity::hasWindowFocus);
        h.main(() -> {
            SmokeInstrumentation.require(CabessaUi.colors(activity).dark == dark, "Local tools lost originating appearance");
            SmokeInstrumentation.require(root(activity).getLayoutDirection() == ("he".equals(language) ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR), "Local tools direction differs from originating locale");
            return null;
        });
        h.awaitCommittedFrame(root(activity));
        h.checkAccessibleTargets(activity.getResources().getDisplayMetrics().density);
        h.screenshot(name);
    }
    private void configure(String language, boolean dark, boolean large) throws Exception {
        h.main(() -> {
            SmokeUiActivity.processLocale = Locale.ENGLISH;
            SmokeUiActivity.locale = new Locale(language);
            SmokeUiActivity.dark = dark;
            SmokeUiActivity.fontScale = large ? 1.3f : 1f;
            return null;
        });
    }
    private SmokeUiActivity source() throws Exception { return source("local-source"); }
    private SmokeUiActivity source(String scene) throws Exception {
        SmokeUiActivity source = (SmokeUiActivity) h.startActivitySync(new Intent(h.getTargetContext(), SmokeUiActivity.class)
                .putExtra("scene", scene).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        h.await("local source focused", 5000, source::hasWindowFocus);
        return source;
    }
    private LocalDataActivity open(SmokeUiActivity source, int mode) throws Exception {
        h.await("source focused before local handoff", 5000, source::hasWindowFocus);
        Instrumentation.ActivityMonitor monitor = h.addMonitor(LocalDataActivity.class.getName(), null, false);
        h.main(() -> { LocalDataActivity.start(source, root(source), mode); return null; });
        LocalDataActivity activity = (LocalDataActivity) h.waitForMonitorWithTimeout(monitor, h.scaled(6000));
        h.removeMonitor(monitor);
        SmokeInstrumentation.require(activity != null, "Production local tools Activity did not launch");
        h.await("local tools resumed with focus", 5000, () -> activity.hasWindowFocus() && (Boolean) SmokeInstrumentation.field(activity, "resumed"));
        return activity;
    }
    private SmokeDocumentPickerActivity pick(LocalDataActivity activity, String english, String hebrew) throws Exception {
        Instrumentation.ActivityMonitor monitor = h.addMonitor(SmokeDocumentPickerActivity.class.getName(), null, false);
        click(activity, english, hebrew);
        SmokeDocumentPickerActivity picker = (SmokeDocumentPickerActivity) h.waitForMonitorWithTimeout(monitor, h.scaled(5000));
        h.removeMonitor(monitor);
        SmokeInstrumentation.require(picker != null, "Real synthetic picker Activity did not launch");
        h.await("picker focused and owner paused", 5000, () -> picker.hasWindowFocus()
                && !(Boolean) SmokeInstrumentation.field(activity, "resumed"));
        return picker;
    }
    private void importPreview(LocalDataActivity activity, byte[] bytes) throws Exception {
        supplyInput(bytes);
        SmokeDocumentPickerActivity picker = pick(activity, "Import choices", "ייבוא בחירות");
        h.main(() -> { picker.respond(Activity.RESULT_OK, SmokeDocumentProvider.uri(false)); return null; });
        waitText(activity, "Review import", "סקירת הייבוא");
    }
    private void supplyInput(byte[] bytes) throws Exception { Files.write(SmokeDocumentProvider.file(h.getTargetContext(), false).toPath(), bytes); }
    private void close(LocalDataActivity activity, SmokeUiActivity source) throws Exception {
        h.main(() -> { if (!activity.isFinishing()) activity.finish(); return null; });
        h.await("local tools return source focus", 5000, source::hasWindowFocus);
    }
    private SmokeCoverActivity cover(Activity activity) throws Exception {
        Instrumentation.ActivityMonitor monitor = h.addMonitor(SmokeCoverActivity.class.getName(), null, false);
        h.main(() -> { activity.startActivity(new Intent(activity, SmokeCoverActivity.class)); return null; });
        SmokeCoverActivity cover = (SmokeCoverActivity) h.waitForMonitorWithTimeout(monitor, h.scaled(5000));
        h.removeMonitor(monitor);
        SmokeInstrumentation.require(cover != null, "Synthetic cover did not launch");
        h.await("cover focused", 5000, cover::hasWindowFocus);
        return cover;
    }
    private Object guide(SmokeUiActivity source) throws Exception {
        h.await("source focused before guide", 3000, source::hasWindowFocus);
        Object screen = h.main(() -> {
            SmokeInstrumentation.require(Onboarding.show(source, root(source)) != null, "Production guide did not open");
            Field open = Onboarding.class.getDeclaredField("open");open.setAccessible(true);
            return ((WeakReference<?>) open.get(null)).get();
        });
        h.await("guide focused", 3000, () -> ((Dialog) SmokeInstrumentation.field(screen, "dialog")).getWindow().getDecorView().hasWindowFocus());
        return screen;
    }
    private void click(LocalDataActivity activity, String english, String hebrew) throws Exception {
        h.await("local action focused: " + english, 5000, activity::hasWindowFocus);
        h.main(() -> {
            View view = clickable(text(root(activity), english, hebrew));
            SmokeInstrumentation.require(view != null && view.isAttachedToWindow() && view.hasWindowFocus()
                    && view.performClick(), "No current local action: " + english);
            return null;
        });
        h.waitForIdleSync();
    }
    private void waitText(LocalDataActivity activity, String english, String hebrew) throws Exception {
        h.await("local page: " + english, 8000, () -> activity.hasWindowFocus() && text(root(activity), english, hebrew) != null);
    }
    private static View root(Activity activity) { return ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0); }
    private static View text(View root, String english, String hebrew) {
        if (root instanceof TextView) {
            String value = ((TextView) root).getText().toString();
            if (english.equals(value) || hebrew.equals(value)) return root;
        }
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View value = text(((ViewGroup) root).getChildAt(i), english, hebrew);
            if (value != null) return value;
        }
        return null;
    }
    private static TextView containing(View root, String value) {
        if (root instanceof TextView && ((TextView) root).getText().toString().contains(value)) return (TextView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            TextView found = containing(((ViewGroup) root).getChildAt(i), value);
            if (found != null) return found;
        }
        return null;
    }
    private static View clickable(View view) {
        while (view != null && !view.hasOnClickListeners()) view = view.getParent() instanceof View ? (View) view.getParent() : null;
        return view;
    }
    private ScopedContentMutes.Snapshot snapshot(SmokeUiActivity source) throws Exception { return h.main(() -> ScopedContentMutes.snapshot(source, "100")); }
    private void unchanged(SmokeUiActivity source, ScopedContentMutes.Snapshot expected) throws Exception {
        ScopedContentMutes.Snapshot actual = snapshot(source);
        SmokeInstrumentation.require(actual.valid && actual.feed.equals(expected.feed) && actual.stories.equals(expected.stories), "Local choices changed without their current reviewed approval");
    }
    private void otherOwnerUnchanged(SmokeUiActivity source) throws Exception {
        ScopedContentMutes.Snapshot other = h.main(() -> ScopedContentMutes.snapshot(source, "200"));
        SmokeInstrumentation.require(other.valid && other.feed.equals(Map.of("987", "other_account"))
                && other.stories.equals(Map.of("987", "other_account")), "Another account's choices changed");
    }
    private void seed(SmokeUiActivity source) throws Exception {
        h.main(() -> {
            SmokeInstrumentation.require(FeedPostState.setFilter(source, "100", false), "Could not reset synthetic viewed filter");
            SmokeInstrumentation.require(FeedPostState.mark(source, "100", "876543210987654321_100", false), "Could not clear synthetic diagnostic mark");
            for (String owner : new String[]{"100", "200"}) {
                Map<String,String> feed = "100".equals(owner) ? Map.of("123", "example_profile", "789", "third_profile") : Map.of("987", "other_account");
                Map<String,String> stories = "100".equals(owner) ? Map.of("456", "second_profile", "789", "third_profile") : Map.of("987", "other_account");
                ScopedContentMutes.ReplaceResult result = ScopedContentMutes.replace(source, owner, ScopedContentMutes.snapshot(source, owner), feed, stories);
                SmokeInstrumentation.require(result == ScopedContentMutes.ReplaceResult.APPLIED || result == ScopedContentMutes.ReplaceResult.UNCHANGED, "Could not seed synthetic local choices");
            }
            return null;
        });
    }
    private static byte[] incoming(String owner) {
        return ("{\"format\":\"cabessa-content-preferences\",\"version\":1,\"owner\":\"" + owner
                + "\",\"feed\":[{\"id\":\"123\",\"name\":\"updated_profile\"},{\"id\":\"999\",\"name\":\"new_hidden_account\"}],"
                + "\"stories\":[{\"id\":\"999\",\"name\":\"story_label\"}]}\n").getBytes(StandardCharsets.UTF_8);
    }
}
