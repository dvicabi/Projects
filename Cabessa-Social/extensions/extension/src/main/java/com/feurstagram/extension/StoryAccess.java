package com.feurstagram.extension;

/**
 * A second Story exclusion boundary at the native cached-item accessor.
 * The session is supplied by that accessor; never infer it from the foreground Activity.
 */
public final class StoryAccess {
    private StoryAccess() {}

    // Exact native bridges, resolved and validated by StoryExclusionsPatch.
    static String nativeType(Object model) { return null; }
    static String nativeAuthorId(Object model) { return null; }
    static String nativeOwner(Object session) { return null; }
    static Object nativeModel(Object wrapper) { return null; }
    public static Object nativePlaceholder(Object model) { return null; }

    static boolean storyType(String type) {
        return "user_reel".equals(type) || "private_story".equals(type)
                || "fan_club_story".equals(type) || "expiring_story_reel".equals(type)
                || "highlight_reel".equals(type) || "highlight_rewind_reel".equals(type);
    }

    public static boolean hides(Object model, Object session) {
        try {
            if (!storyType(nativeType(model))) return false;
            String owner = FeedMuteRules.id(nativeOwner(session));
            String author = FeedMuteRules.id(nativeAuthorId(model));
            // An unknown identity must not borrow another account's preferences.
            // Keep the owner's own Stories, uploads and archive available.
            if (owner == null || author == null || owner.equals(author)) return false;
            return ScopedContentMutes.hidesStory(owner, author);
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    public static boolean hidesWrapper(Object wrapper, Object session) {
        try { return hides(nativeModel(wrapper), session); }
        catch (RuntimeException | LinkageError ignored) { return false; }
    }
}
