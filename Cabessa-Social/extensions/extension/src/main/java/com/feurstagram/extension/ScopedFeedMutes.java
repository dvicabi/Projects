package com.feurstagram.extension;

import android.content.Context;
import java.util.Map;
import java.util.Set;

/** Compatibility entry points for existing feed filtering and feed-only menu actions. */
final class ScopedFeedMutes {
    private ScopedFeedMutes() {}
    static Map<String,String> hidden(Context context, String owner) {
        return ScopedContentMutes.feedHidden(context, owner);
    }
    static Set<String> hiddenIds(String owner) {
        return ScopedContentMutes.hiddenIds(owner, ScopedContentMutes.Target.FEED);
    }
    static boolean set(Context context, String owner, String id, String name, boolean hide) {
        return ScopedContentMutes.set(context, owner, id, name, ScopedContentMutes.Target.FEED, hide);
    }
}
