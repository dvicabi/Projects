package com.feurstagram.extension;

import java.nio.charset.StandardCharsets;

/**
 * An on-demand, allowlisted local snapshot, never a logger or an uploader.
 * Account and content objects are reduced to bounded counts immediately and
 * are not retained by the report. The caller owns the preview/save decision.
 */
final class LocalDiagnostics {
    static final int SCHEMA_VERSION = 1;
    static final int MAX_REPORT_BYTES = 2048;
    private static final int MAX_COUNT = 10000;
    private LocalDiagnostics() {}

    private enum StoreState {
        READY("ready"), UNAVAILABLE("unavailable"), RESTART_REQUIRED("restart_required");
        final String value;
        StoreState(String value) { this.value = value; }
    }

    static final class Report {
        private final String release, language;
        private final int api, feed, stories, both, viewed;
        private final boolean dark, account, hideViewed;
        private final StoreState contentState, viewedState;
        private final String text;

        private Report(String release, int api, String language, boolean dark,
                       boolean account, StoreState contentState, int feed,
                       int stories, int both, StoreState viewedState, int viewed,
                       boolean hideViewed) {
            this.release = release; this.api = api; this.language = language;
            this.dark = dark; this.account = account; this.contentState = contentState;
            this.feed = feed; this.stories = stories; this.both = both;
            this.viewedState = viewedState; this.viewed = viewed; this.hideViewed = hideViewed;
            // All string values are constants, a bounded numeric release, or an
            // enum/normalization result. No caller-provided string is interpolated.
            text = "{\n"
                    + "  \"format\": \"cabessa-local-diagnostics\",\n"
                    + "  \"schema_version\": " + SCHEMA_VERSION + ",\n"
                    + "  \"scope\": \"local_snapshot_only\",\n"
                    + "  \"release\": \"" + release + "\",\n"
                    + "  \"android_api\": " + number(api) + ",\n"
                    + "  \"language\": \"" + language + "\",\n"
                    + "  \"theme\": \"" + (dark ? "dark" : "light") + "\",\n"
                    + "  \"account_context\": \"" + (account ? "available" : "unavailable") + "\",\n"
                    + "  \"content_preferences\": {\n"
                    + "    \"state\": \"" + contentState.value + "\",\n"
                    + "    \"feed_hidden_count\": " + number(feed) + ",\n"
                    + "    \"story_hidden_count\": " + number(stories) + ",\n"
                    + "    \"both_hidden_count\": " + number(both) + "\n"
                    + "  },\n"
                    + "  \"viewed_preferences\": {\n"
                    + "    \"state\": \"" + viewedState.value + "\",\n"
                    + "    \"manual_mark_count\": " + number(viewed) + ",\n"
                    + "    \"hide_viewed\": " + (viewed < 0 ? "null" : Boolean.toString(hideViewed)) + "\n"
                    + "  },\n"
                    + "  \"network_checks\": \"not_run\"\n"
                    + "}\n";
            if (text.getBytes(StandardCharsets.UTF_8).length > MAX_REPORT_BYTES)
                throw new IllegalStateException("Local diagnostic report exceeds its fixed bound");
        }

        /** Exactly the saved JSON, suitable for a selectable full-data preview. */
        String text() { return text; }

        /** Every caller receives a new buffer; a file writer cannot alter the preview. */
        byte[] bytes() { return text.getBytes(StandardCharsets.UTF_8); }

        /** A translated preview of every data value, without exposing identities. */
        String summary(boolean hebrew) {
            String unknown = hebrew ? "לא זמין" : "Unavailable";
            String locale = "he".equals(language) ? (hebrew ? "עברית" : "Hebrew")
                    : "en".equals(language) ? (hebrew ? "אנגלית" : "English")
                    : (hebrew ? "אחרת" : "Other");
            StringBuilder out = new StringBuilder(512);
            out.append(hebrew ? "אבחון מקומי של Cabessa Social" : "Cabessa Social local diagnostics")
                    .append('\n').append(hebrew ? "פורמט אבחון: " : "Diagnostic format: ")
                    .append("cabessa-local-diagnostics · ").append(SCHEMA_VERSION)
                    .append('\n').append(hebrew ? "גרסה: " : "Release: ").append(release)
                    .append('\n').append("Android API: ").append(api < 0 ? unknown : Integer.toString(api))
                    .append('\n').append(hebrew ? "שפה: " : "Language: ").append(locale)
                    .append('\n').append(hebrew ? "תצוגה: " : "Appearance: ")
                    .append(dark ? (hebrew ? "כהה" : "Dark") : (hebrew ? "בהירה" : "Light"))
                    .append('\n').append(hebrew ? "הקשר חשבון פעיל: " : "Current account context: ")
                    .append(account ? (hebrew ? "זמין" : "Available") : unknown)
                    .append("\n\n").append(hebrew ? "העדפות תוכן: " : "Content preferences: ")
                    .append(stateLabel(contentState, hebrew))
                    .append('\n').append(hebrew ? "הסתרה בפיד: " : "Hidden in feed: ")
                    .append(countLabel(feed, unknown))
                    .append('\n').append(hebrew ? "הסתרה בסטורי: " : "Hidden in Stories: ")
                    .append(countLabel(stories, unknown))
                    .append('\n').append(hebrew ? "הסתרה בשניהם: " : "Hidden in both: ")
                    .append(countLabel(both, unknown))
                    .append("\n\n").append(hebrew ? "העדפות סימון נצפו: " : "Manually viewed preferences: ")
                    .append(stateLabel(viewedState, hebrew))
                    .append('\n').append(hebrew ? "מספר סימונים ידניים: " : "Manual marks: ")
                    .append(countLabel(viewed, unknown))
                    .append('\n').append(hebrew ? "הסתרת פוסטים שסומנו: " : "Hide marked posts: ")
                    .append(viewed < 0 ? unknown : hideViewed
                            ? (hebrew ? "פעילה" : "Enabled") : (hebrew ? "כבויה" : "Disabled"))
                    .append("\n\n").append(hebrew
                            ? "תמונת מצב מקומית בלבד. בדיקות רשת ושרת לא בוצעו."
                            : "Local snapshot only. Network and server checks were not run.");
            return out.toString();
        }
    }

    /**
     * Call only after an explicit diagnostic action. currentAccount means the
     * caller just verified its original native session; it is not login proof.
     * Unknown or quarantined stores never masquerade as zero saved choices.
     */
    static Report create(int androidApi, String localeLanguage, boolean dark,
                         boolean currentAccount, ScopedContentMutes.Snapshot content,
                         boolean contentRestartRequired, FeedPostState.Snapshot viewed,
                         boolean viewedRestartRequired) {
        int feedCount = -1, storyCount = -1, bothCount = -1, viewedCount = -1;
        boolean hideViewed = false;
        StoreState contentState = StoreState.UNAVAILABLE, viewedState = StoreState.UNAVAILABLE;
        if (currentAccount) {
            if (contentRestartRequired) contentState = StoreState.RESTART_REQUIRED;
            else if (content != null && content.valid && content.feed.size() <= MAX_COUNT
                    && content.stories.size() <= MAX_COUNT) {
                feedCount = content.feed.size(); storyCount = content.stories.size(); bothCount = 0;
                for (String id : content.feed.keySet()) if (content.stories.containsKey(id)) bothCount++;
                contentState = StoreState.READY;
            }
            if (viewedRestartRequired) viewedState = StoreState.RESTART_REQUIRED;
            else if (viewed != null && viewed.valid && viewed.confirmed && viewed.viewed.size() <= MAX_COUNT) {
                viewedCount = viewed.viewed.size(); hideViewed = viewed.hideViewed;
                viewedState = StoreState.READY;
            }
        }
        String language = "he".equalsIgnoreCase(localeLanguage) || "iw".equalsIgnoreCase(localeLanguage)
                ? "he" : "en".equalsIgnoreCase(localeLanguage) ? "en" : "other";
        return new Report(safeRelease(), androidApi >= 1 && androidApi <= 1000 ? androidApi : -1,
                language, dark, currentAccount, contentState, feedCount, storyCount, bothCount,
                viewedState, viewedCount, hideViewed);
    }

    private static String safeRelease() {
        String value = Config.RELEASE_VERSION;
        return value != null && value.length() <= 32
                && value.matches("[0-9]+(?:\\.[0-9]+){1,3}(?:-(?:alpha|beta|rc)\\.[0-9]+)?")
                ? value : "unknown";
    }
    private static String number(int value) { return value < 0 ? "null" : Integer.toString(value); }
    private static String countLabel(int value, String unknown) {
        return value < 0 ? unknown : Integer.toString(value);
    }
    private static String stateLabel(StoreState state, boolean hebrew) {
        switch (state) {
            case READY: return hebrew ? "זמינות" : "Available";
            case RESTART_REQUIRED: return hebrew ? "נדרשת הפעלה מחדש" : "Restart required";
            default: return hebrew ? "לא זמינות" : "Unavailable";
        }
    }
}
