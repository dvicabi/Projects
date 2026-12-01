package com.feurstagram.extension;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Local, explicitly previewed file operations. No network or native social mutation. */
public final class LocalDataActivity extends Activity {
    static final int CONTENT = 0, DIAGNOSTICS = 1;
    private static final int PICK_IMPORT = 901, SAVE_CONTENT = 902, SAVE_DIAGNOSTICS = 903;
    private static final String EXTRA_TICKET = "com.feurstagram.extension.LOCAL_DATA_TICKET";
    private static final String EXTRA_MODE = "com.feurstagram.extension.LOCAL_DATA_MODE";
    private static final int PAGE_SIZE = 20;
    private final Handler main = new Handler(Looper.getMainLooper());
    private LocalDataSession access;
    private Settings.Page page;
    private boolean resumed, expired, refreshOnResume, interruptedSave;
    private int pickerRequest, resultRequest, rowOffset, ioRequest;
    private Uri resultUri;
    private long operation;
    private LocalDocumentIO.Job io;
    private byte[] exportBytes;
    private ContentPreferencesBackup.Document document;
    private ContentPreferencesBackup.Preview preview;
    private LocalDiagnostics.Report diagnostic;
    private final Runnable identityWatch = new Runnable() {
        @Override public void run() {
            if (expired || !resumed) return;
            if (!identity()) { expire(); return; }
            main.postDelayed(this, 250L);
        }
    };

    static void start(Activity source, View anchor, int mode) {
        LocalDataSession lease = LocalDataSession.begin(source, anchor);
        if (lease == null) {
            Toast.makeText(source, Settings.label(source, "Open these tools from the current account's settings.",
                    "יש לפתוח את הכלים מתוך ההגדרות של החשבון הפעיל."), Toast.LENGTH_LONG).show();
            return;
        }
        try {
            source.startActivity(new Intent(source, LocalDataActivity.class)
                    .putExtra(EXTRA_TICKET, lease.ticket).putExtra(EXTRA_MODE, mode));
        } catch (RuntimeException error) {
            lease.close();
            Toast.makeText(source, Settings.label(source, "Could not open local data tools.",
                    "לא ניתן לפתוח את כלי הנתונים המקומיים."), Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void attachBaseContext(Context base) {
        // Activity/PhoneWindow may resolve resources before onCreate. Configure
        // the base now; late applyOverrideConfiguration throws on real Android.
        Configuration appearance = LocalDataSession.pendingAppearance();
        super.attachBaseContext(appearance == null ? base : base.createConfigurationContext(appearance));
    }

    @Override protected void onCreate(Bundle saved) {
        access = saved == null ? LocalDataSession.take(getIntent().getLongExtra(EXTRA_TICKET, 0)) : null;
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(saved);
        if (access == null) { finish(); return; }
        access.onExpired(this::expire);
        if (expired) return;
        if (getIntent().getIntExtra(EXTRA_MODE, CONTENT) == DIAGNOSTICS) showDiagnostics();
        else showHome(null);
        if (!expired && !isFinishing()) styleWindow();
    }

    private void styleWindow() {
        Window window = getWindow();
        // getInsetsController() dereferences PhoneWindow's decor on API 35.
        // Install the content/decor before asking Android for that controller.
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        boolean light = CabessaUi.isLight(CabessaUi.colors(this).background);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(light ? flags : 0, flags);
            }
        } else {
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(light ? flags : 0);
        }
    }

    private String tr(String en, String he) { return Settings.label(this, en, he); }
    private boolean identity() { return access != null && access.current() && !expired && !isFinishing() && !isDestroyed(); }
    private boolean actionable() { return identity() && resumed && hasWindowFocus() && pickerRequest == 0 && io == null; }

    private void guardedClick(View view, boolean whileBusy, Runnable run) {
        final View ownedPage = page.root;
        view.setOnClickListener(clicked -> {
            if (!identity()) { expire(); return; }
            if (!resumed || !hasWindowFocus() || pickerRequest != 0 || (!whileBusy && io != null)
                    || page.root != ownedPage || !clicked.isAttachedToWindow() || !clicked.hasWindowFocus()) return;
            run.run();
        });
    }

    private void newPage(String title, String subtitle) {
        page = Settings.newPage(this);
        page.header.setPadding(0, Settings.dp(this, 4), 0, Settings.dp(this, 10));
        Settings.addPageTitle(page, title, subtitle);
        setContentView(page.root);
    }

    private TextView paragraph(String text) {
        TextView view = new TextView(this);
        Settings.body(view);
        view.setText(text);
        view.setPadding(0, Settings.dp(this, 6), 0, Settings.dp(this, 12));
        page.content.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private Button action(String en, String he, boolean primary, Runnable run) {
        Button button = page.addAction(primary ? CabessaUi.primaryButton(this, tr(en, he))
                : CabessaUi.secondaryButton(this, tr(en, he)));
        guardedClick(button, false, run);
        return button;
    }

    private void clearPreview() {
        exportBytes = null;
        document = null;
        preview = null;
        diagnostic = null;
        rowOffset = 0;
    }

    private void showHome(String message) {
        if (getIntent().getIntExtra(EXTRA_MODE, CONTENT) == DIAGNOSTICS) {
            showDiagnostics();
            if (message != null && !expired) {
                TextView notice = paragraph(message);
                page.content.removeView(notice);
                page.content.addView(notice, 0);
                notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            }
            return;
        }
        clearPreview();
        newPage(tr("Content backup", "גיבוי בחירות התוכן"),
                tr("Your Feed and Story choices, for this account.", "הבחירות שלך לפיד ולסטורי, בחשבון הזה."));
        if (message != null) paragraph(message).setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        page.content.addView(group);
        LinearLayout save = Settings.makeRow(this, group, tr("Export choices", "ייצוא בחירות"),
                tr("Review your saved choices, then choose where to save a backup.", "סקירת הבחירות השמורות ושמירת גיבוי במיקום שתבחר."));
        Settings.addChevron(save);
        guardedClick(save, false, this::prepareExport);
        LinearLayout restore = Settings.makeRow(this, group, tr("Import choices", "ייבוא בחירות"),
                tr("Review a backup before replacing this account's choices.", "סקירת גיבוי לפני החלפת הבחירות של החשבון הזה."));
        Settings.addChevron(restore);
        guardedClick(restore, false, () -> chooseFile(PICK_IMPORT));
        Settings.sealGroup(this, group);
        paragraph(tr("Backups include account IDs and the handles of accounts you hid. Keep the file private; it is not encrypted.",
                "הגיבוי מכיל מזהי חשבונות ושמות משתמש של חשבונות שהסתרת. יש לשמור אותו במקום פרטי; הקובץ אינו מוצפן."));
        paragraph(tr("Only Feed and Story choices are included. Display preferences and manually viewed history stay on this phone.",
                "הגיבוי כולל רק בחירות פיד וסטורי. הגדרות התצוגה והסימונים הידניים של פוסטים שנצפו נשארים בטלפון."));
        action("Back", "חזרה", false, this::finish);
    }

    private void prepareExport() {
        if (!identity()) { expire(); return; }
        try {
            ScopedContentMutes.Snapshot snapshot = ScopedContentMutes.snapshot(this, access.owner);
            exportBytes = ContentPreferencesBackup.export(access.owner, snapshot);
            document = ContentPreferencesBackup.parse(exportBytes);
            preview = null;
            diagnostic = null;
            rowOffset = 0;
            showChoices(false);
        } catch (IOException | RuntimeException error) { showHome(storageMessage()); }
    }

    private String storageMessage() {
        return ScopedContentMutes.restartRequired(access.owner)
                ? tr("Storage needs a restart before these choices can be changed or exported.",
                    "נדרשת הפעלה מחדש לפני שאפשר לשנות או לייצא את הבחירות השמורות.")
                : tr("The saved choices are unavailable. No choices were changed.",
                    "הבחירות השמורות אינן זמינות. לא בוצע שינוי בבחירות.");
    }

    private void showChoices(boolean importing) {
        ContentPreferencesBackup.Document data = importing ? preview.after : document;
        newPage(importing ? tr("Review import", "סקירת הייבוא") : tr("Review backup", "סקירת הגיבוי"),
                importing ? tr("This backup matches the current account.", "הגיבוי מתאים לחשבון המחובר.")
                        : tr("Review exactly which accounts will be included.", "אפשר לבדוק אילו חשבונות ייכללו בקובץ."));
        paragraph(tr("Hidden in feed: ", "מוסתרים בפיד: ") + data.feed.size()
                + "   ·   " + tr("Stories: ", "בסטורי: ") + data.stories.size()
                + "\n" + tr("Both: ", "בשניהם: ") + data.bothCount());
        if (importing) {
            paragraph(tr("This replaces this account's saved choices. Accounts removed from the backup will become visible again.",
                    "הייבוא יחליף את הבחירות השמורות בחשבון הזה. חשבונות שהוסרו מהגיבוי יחזרו להיות גלויים."));
            paragraph(tr("Feed · hide ", "פיד · הסתרה של ") + preview.feedAdded
                    + tr(" · show again ", " · הצגה מחדש של ") + preview.feedRemoved
                    + "\n" + tr("Stories · hide ", "סטורי · הסתרה של ") + preview.storyAdded
                    + tr(" · show again ", " · הצגה מחדש של ") + preview.storyRemoved);
            if (preview.feedRenamed + preview.storyRenamed > 0)
                paragraph(tr("Saved handle labels will also be updated: ", "גם שמות המשתמש השמורים יעודכנו: ")
                        + (preview.feedRenamed + preview.storyRenamed));
            paragraph(tr("Names below are saved labels from your choices or this file; they have not been checked against Instagram now. Other accounts, display settings and viewed history are unchanged.",
                    "שמות המשתמש למטה נלקחו מהבחירות השמורות או מהקובץ, ולא נבדקו כעת מול אינסטגרם. בחירות של חשבונות אחרים, התצוגה והיסטוריית הסימון לא ישתנו."));
        } else {
            paragraph(tr("This unencrypted file contains your account ID and the IDs and handles below. Choose a private location.",
                    "הקובץ אינו מוצפן ומכיל את מזהה החשבון שלך ואת מזהי החשבונות ושמות המשתמש למטה. יש לבחור מיקום פרטי."));
        }
        TreeSet<String> all = new TreeSet<>(data.feed.keySet());
        all.addAll(data.stories.keySet());
        if (importing) {
            // Removed hides are part of the decision too. A count alone cannot
            // tell the user which accounts this import would make visible.
            all.addAll(preview.before.feed.keySet());
            all.addAll(preview.before.stories.keySet());
        }
        List<String> ids = new ArrayList<>(all);
        rowOffset = Math.max(0, Math.min(rowOffset, Math.max(0, ids.size() - 1)));
        int end = Math.min(ids.size(), rowOffset + PAGE_SIZE);
        if (ids.isEmpty()) paragraph(tr("No accounts are hidden in this backup.", "אין חשבונות מוסתרים בגיבוי הזה."));
        else {
            paragraph(tr("Accounts ", "חשבונות ") + (rowOffset + 1) + "–" + end + tr(" of ", " מתוך ") + ids.size());
            LinearLayout rows = new LinearLayout(this);
            rows.setOrientation(LinearLayout.VERTICAL);
            page.content.addView(rows);
            for (int i = rowOffset; i < end; i++) {
                String id = ids.get(i);
                String beforeFeed = importing ? preview.before.feed.get(id) : null;
                String beforeStory = importing ? preview.before.stories.get(id) : null;
                String afterFeed = data.feed.get(id), afterStory = data.stories.get(id);
                String name = afterFeed != null ? afterFeed : afterStory != null ? afterStory
                        : beforeFeed != null ? beforeFeed : beforeStory;
                String detail = tr("Account ID: ", "מזהה חשבון: ") + id;
                if (importing) {
                    detail += "\n" + tr("Feed: ", "פיד: ") + changeLabel(beforeFeed, afterFeed)
                            + "\n" + tr("Stories: ", "סטורי: ") + changeLabel(beforeStory, afterStory);
                } else {
                    detail += "\n" + (afterFeed != null && afterStory != null ? tr("Feed and Stories", "פיד וסטורי")
                            : afterFeed != null ? tr("Feed only", "פיד בלבד") : tr("Stories only", "סטורי בלבד"));
                }
                // A renamed account may have different saved labels per channel.
                // Show each effective label and every rename rather than hiding
                // one behind the chosen row title. Stable IDs decide the rule.
                detail += handleDetail(tr("Feed handle: ", "שם בפיד: "), name, beforeFeed, afterFeed);
                detail += handleDetail(tr("Story handle: ", "שם בסטורי: "), name, beforeStory, afterStory);
                Settings.makeRow(this, rows, "@" + name, detail);
            }
            Settings.sealGroup(this, rows);
            if (ids.size() > PAGE_SIZE) {
                LinearLayout navigation = new LinearLayout(this);
                Button previous = CabessaUi.secondaryButton(this, tr("Previous", "הקודם"));
                Button next = CabessaUi.secondaryButton(this, tr("Next", "הבא"));
                previous.setEnabled(rowOffset > 0);
                next.setEnabled(end < ids.size());
                guardedClick(previous, false, () -> { rowOffset -= PAGE_SIZE; showChoices(importing); });
                guardedClick(next, false, () -> { rowOffset += PAGE_SIZE; showChoices(importing); });
                navigation.addView(previous, new LinearLayout.LayoutParams(0, -2, 1));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                lp.setMarginStart(Settings.dp(this, 8));
                navigation.addView(next, lp);
                page.content.addView(navigation);
            }
        }
        action("Back", "חזרה", false, () -> showHome(null));
        if (importing) {
            if (preview.changed()) action("Apply import", "אישור ייבוא", true, this::applyImport);
            else paragraph(tr("These choices are already saved. There is nothing to change.", "הבחירות האלה כבר שמורות. אין שינוי להחיל."));
        } else action("Save file", "שמירת קובץ", true, () -> chooseFile(SAVE_CONTENT));
    }

    private String changeLabel(String before, String after) {
        if (before == null && after != null) return tr("Hide", "להסתיר");
        if (before != null && after == null) return tr("Show again", "להציג מחדש");
        return after == null ? tr("Stays visible", "נשאר גלוי") : tr("Stays hidden", "נשאר מוסתר");
    }

    private String handleDetail(String label, String title, String before, String after) {
        if (before != null && after != null && !before.equals(after))
            return "\n" + label + displayHandle("@" + before + " → @" + after);
        String effective = after != null ? after : before;
        return effective != null && !effective.equals(title) ? "\n" + label + displayHandle("@" + effective) : "";
    }

    /** Keep the neutral @ and arrow inside the Latin run beside a Hebrew label.
     * These isolates are presentation only; stored/exported handles stay unchanged. */
    private static String displayHandle(String handle) { return "\u2066" + handle + "\u2069"; }

    private void applyImport() {
        if (!actionable() || preview == null) return;
        // Main-thread identity check and atomic compare/replace are adjacent.
        // The store rechecks the preview baseline and quarantines ambiguous writes.
        ScopedContentMutes.ReplaceResult result = ContentPreferencesBackup.apply(this, access.owner, preview);
        switch (result) {
            case APPLIED: showHome(tr("Your Feed and Story choices were imported.", "בחירות הפיד והסטורי יובאו בהצלחה.")); break;
            case UNCHANGED: showHome(tr("These choices are already saved.", "הבחירות האלה כבר שמורות.")); break;
            case STALE: showHome(tr("Your choices changed after the preview. Open the backup again to review the new differences.",
                    "הבחירות השתנו מאז הסקירה. יש לפתוח שוב את הגיבוי כדי לבדוק את ההבדלים המעודכנים.")); break;
            default: showHome(storageMessage());
        }
    }

    private void showDiagnostics() {
        if (!identity()) { expire(); return; }
        clearPreview();
        String language = getResources().getConfiguration().getLocales().get(0).getLanguage();
        boolean dark = !CabessaUi.isLight(CabessaUi.colors(this).background);
        diagnostic = LocalDiagnostics.create(Build.VERSION.SDK_INT, language, dark, true,
                ScopedContentMutes.snapshot(this, access.owner), ScopedContentMutes.restartRequired(access.owner),
                FeedPostState.snapshot(this, access.owner), FeedPostState.restartRequired(access.owner));
        newPage(tr("Local diagnostics", "אבחון מקומי"), tr("Review the report before saving it.", "אפשר לסקור את הדוח לפני שמירה."));
        paragraph(tr("The report contains version details, local storage status and counts. It contains no account names or IDs, messages, media or login data. Saving does not send it to anyone.",
                "הדוח מכיל פרטי גרסה, מצב אחסון מקומי וספירות. הוא אינו מכיל שמות או מזהי חשבונות, הודעות, מדיה או פרטי כניסה. שמירה אינה שולחת אותו לאף אחד."));
        paragraph(diagnostic.summary("he".equals(language) || "iw".equals(language)));
        Settings.addSectionLabel(this, page.content, tr("Exact file contents", "תוכן הקובץ המלא"));
        TextView exact = paragraph(diagnostic.text());
        exact.setTextDirection(View.TEXT_DIRECTION_LTR);
        exact.setTypeface(Typeface.MONOSPACE);
        exact.setTextSize(12);
        exact.setTextIsSelectable(true);
        action("Back", "חזרה", false, this::finish);
        action("Save file", "שמירת קובץ", true, () -> chooseFile(SAVE_DIAGNOSTICS));
    }

    private void chooseFile(int request) {
        if (!actionable()) return;
        if (request == SAVE_CONTENT && exportBytes == null || request == SAVE_DIAGNOSTICS && diagnostic == null) return;
        Intent intent = new Intent(request == PICK_IMPORT ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .setType("application/json").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        if (request == SAVE_CONTENT) intent.putExtra(Intent.EXTRA_TITLE, "cabessa-content-preferences.json");
        if (request == SAVE_DIAGNOSTICS) intent.putExtra(Intent.EXTRA_TITLE, "cabessa-diagnostics-" + Config.RELEASE_VERSION + ".json");
        pickerRequest = request;
        try { startActivityForResult(intent, request); }
        catch (RuntimeException error) {
            pickerRequest = 0;
            showHome(tr("No file picker is available. Your choices were not changed.", "בורר הקבצים אינו זמין. הבחירות שלך לא השתנו."));
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != pickerRequest || pickerRequest == 0) return;
        pickerRequest = 0;
        if (!identity()) { expire(); return; }
        if (result != RESULT_OK) return;
        Uri uri = data == null ? null : data.getData();
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null
                || data.getClipData() != null && data.getClipData().getItemCount() != 1) {
            showHome(tr("The selected document could not be opened.", "לא ניתן לפתוח את המסמך שנבחר."));
            return;
        }
        resultUri = uri;
        resultRequest = request;
        // onActivityResult may run before onResume and window focus. Never use
        // it as foreground authority, and never apply an import from a callback.
        processResultWhenFocused();
    }

    private void processResultWhenFocused() {
        if (!actionable() || resultUri == null) return;
        Uri uri = resultUri;
        int request = resultRequest;
        resultUri = null;
        resultRequest = 0;
        final long ticket = ++operation;
        ioRequest = request;
        byte[] output = request == SAVE_CONTENT ? exportBytes : request == SAVE_DIAGNOSTICS && diagnostic != null ? diagnostic.bytes() : null;
        if (request != PICK_IMPORT && output == null) { showHome(null); return; }
        newPage(tr("Local file", "קובץ מקומי"), request == PICK_IMPORT
                ? tr("Reading the selected backup…", "קורא את הגיבוי שנבחר…")
                : tr("Saving the reviewed file…", "שומר את הקובץ שסקרת…"));
        paragraph(tr("You can go back to cancel. Your Instagram account is not changed by reading or saving a file.",
                "אפשר לחזור כדי לבטל. קריאה או שמירה של קובץ אינן משנות את החשבון שלך באינסטגרם."));
        Button cancel = page.addAction(CabessaUi.secondaryButton(this, tr("Cancel", "ביטול")));
        guardedClick(cancel, true, () -> {
            cancelIO();
            showHome(request == PICK_IMPORT ? tr("Import cancelled.", "הייבוא בוטל.") : incompleteFileMessage());
        });
        LocalDocumentIO.Callback done = (bytes, success) -> {
            if (ticket != operation || expired) return;
            io = null;
            ioRequest = 0;
            if (!actionable()) {
                if (request != PICK_IMPORT) interruptedSave = true;
                clearPreview();
                if (!identity()) expire(); else refreshOnResume = true;
                return;
            }
            if (!success) {
                showHome(request == PICK_IMPORT ? tr("The file could not be read. No choices were changed.",
                        "לא ניתן לקרוא את הקובץ. לא בוצע שינוי בבחירות.") : incompleteFileMessage());
                return;
            }
            if (request == PICK_IMPORT) receiveImport(bytes);
            else {
                clearPreview();
                newPage(tr("File saved", "הקובץ נשמר"), tr("Saved to the location you selected.", "נשמר במיקום שבחרת."));
                paragraph(request == SAVE_DIAGNOSTICS
                        ? tr("You can choose to share the diagnostic file yourself. It has not been sent to anyone.", "אפשר לשתף את קובץ האבחון לפי בחירתך. הוא לא נשלח לאף אחד.")
                        : tr("Keep this backup private. It contains your content choices and account identifiers.", "יש לשמור את הגיבוי במקום פרטי. הוא מכיל בחירות תוכן ומזהי חשבונות."));
                action("Done", "סיום", true, this::finish);
            }
        };
        io = request == PICK_IMPORT ? LocalDocumentIO.read(this, uri, done) : LocalDocumentIO.write(this, uri, output, done);
    }

    private void receiveImport(byte[] bytes) {
        if (!identity()) { expire(); return; }
        try {
            ContentPreferencesBackup.Document incoming = ContentPreferencesBackup.parse(bytes);
            if (!access.owner.equals(incoming.owner)) {
                showHome(tr("This backup belongs to a different account. Switch accounts and open the tools again.",
                        "הגיבוי שייך לחשבון אחר. יש לעבור לחשבון המתאים ולפתוח שוב את הכלים."));
                return;
            }
            preview = ContentPreferencesBackup.preview(access.owner, ScopedContentMutes.snapshot(this, access.owner), incoming);
            document = null;
            diagnostic = null;
            exportBytes = null;
            rowOffset = 0;
            showChoices(true);
        } catch (IOException | IllegalArgumentException error) {
            showHome(tr("This backup is invalid, unsupported, too large, or the saved choices are unavailable. No choices were changed.",
                    "הגיבוי אינו תקין, אינו נתמך, גדול מדי, או שהבחירות השמורות אינן זמינות. לא בוצע שינוי בבחירות."));
        }
    }

    private String incompleteFileMessage() {
        return tr("The save did not complete. The selected file may be empty or incomplete; it is not a verified backup.",
                "השמירה לא הושלמה. הקובץ שנבחר עשוי להיות ריק או חלקי; אין להשתמש בו כגיבוי מאומת.");
    }

    private void cancelIO() {
        ++operation;
        LocalDocumentIO.Job old = io;
        io = null;
        ioRequest = 0;
        if (old != null) old.cancel();
        resultUri = null;
        resultRequest = 0;
    }

    private void expire() {
        if (expired) return;
        expired = true;
        cancelIO();
        clearPreview();
        main.removeCallbacksAndMessages(null);
        if (!isFinishing()) {
            Toast.makeText(this, tr("The account context changed. Open the tools again from the current account.",
                    "הקשר החשבון השתנה. יש לפתוח שוב את הכלים מתוך החשבון הפעיל."), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (!identity()) { expire(); return; }
        if (refreshOnResume) {
            refreshOnResume = false;
            showHome(returnMessage());
        }
        main.removeCallbacks(identityWatch);
        main.post(identityWatch);
        processResultWhenFocused();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && resumed && !expired) {
            if (refreshOnResume && identity()) {
                refreshOnResume = false;
                showHome(returnMessage());
            }
            processResultWhenFocused();
        }
    }

    @Override protected void onPause() {
        resumed = false;
        main.removeCallbacks(identityWatch);
        if (pickerRequest == 0) {
            if (ioRequest == SAVE_CONTENT || ioRequest == SAVE_DIAGNOSTICS
                    || resultRequest == SAVE_CONTENT || resultRequest == SAVE_DIAGNOSTICS) interruptedSave = true;
            cancelIO();
            clearPreview();
            refreshOnResume = true;
        }
        super.onPause();
    }

    private String returnMessage() {
        if (interruptedSave) { interruptedSave = false; return incompleteFileMessage(); }
        return tr("The previous preview was closed while the app was in the background. Open it again to continue.",
                "הסקירה הקודמת נסגרה כשהאפליקציה עברה לרקע. יש לפתוח אותה מחדש כדי להמשיך.");
    }

    @Override public void onBackPressed() {
        // finish() owns cancellation, including the incomplete-save notice.
        super.onBackPressed();
    }

    /** Normal return revokes the lease before the origin resumes; no expiry toast. */
    @Override public void finish() {
        boolean leavingSave = !expired && (ioRequest == SAVE_CONTENT || ioRequest == SAVE_DIAGNOSTICS
                || resultRequest == SAVE_CONTENT || resultRequest == SAVE_DIAGNOSTICS);
        expired = true;
        cancelIO();
        clearPreview();
        main.removeCallbacksAndMessages(null);
        if (access != null) access.close();
        access = null;
        if (leavingSave) Toast.makeText(this, incompleteFileMessage(), Toast.LENGTH_LONG).show();
        super.finish();
    }

    @Override protected void onDestroy() {
        expired = true;
        cancelIO();
        clearPreview();
        main.removeCallbacksAndMessages(null);
        if (access != null) access.close();
        access = null;
        super.onDestroy();
    }
}
