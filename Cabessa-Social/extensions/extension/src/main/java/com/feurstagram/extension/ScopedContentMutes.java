package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Explicit local choices, keyed by authenticated account and stable author ID. */
final class ScopedContentMutes {
    enum Target { FEED, STORY, BOTH }
    enum ReplaceResult { APPLIED, UNCHANGED, STALE, INVALID, STORAGE_FAILED, RESTART_REQUIRED }
    // Retain the exact existing feed store/key. Upgrading never hides Stories by implication.
    private static final String PREFS = "cabessa_feed_exclusions_v2";
    private static final int MAX_RULES = 10000;
    private static final Set<String> uncertainOwners = new HashSet<>();
    private static final Map<String,Map<String,String>> confirmedFeedBeforeFailure = new LinkedHashMap<>();
    private static final Map<String,ContentPolicy> storyPolicies = new LinkedHashMap<>(8, .75f, true);
    private static final Map<String,ContentPolicy> feedPolicies = new LinkedHashMap<>(8, .75f, true);
    private static final class ContentPolicy {
        final SharedPreferences store;
        final Set<String> ids;
        ContentPolicy(SharedPreferences store, Set<String> ids) {
            this.store = store;
            this.ids = Collections.unmodifiableSet(new HashSet<>(ids));
        }
    }

    static final class Snapshot {
        final boolean valid;
        final String owner;
        final Map<String,String> feed, stories;
        private Snapshot(boolean valid, String owner, Map<String,String> feed, Map<String,String> stories) {
            this.valid = valid;
            this.owner = owner;
            this.feed = Collections.unmodifiableMap(new LinkedHashMap<>(feed));
            this.stories = Collections.unmodifiableMap(new LinkedHashMap<>(stories));
        }
        boolean hidden(String id, Target target) {
            if (!valid || target == null) return false;
            return target == Target.FEED ? feed.containsKey(id)
                : target == Target.STORY ? stories.containsKey(id)
                : feed.containsKey(id) && stories.containsKey(id);
        }
    }

    private ScopedContentMutes() {}
    private static Snapshot invalid() {
        return new Snapshot(false, null, Collections.emptyMap(), Collections.emptyMap());
    }
    private static SharedPreferences prefs(Context supplied) {
        Context context = supplied != null ? supplied : Config.getAppContext();
        if (context == null) return null;
        Context app = context.getApplicationContext();
        return (app != null ? app : context).getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    private static Map<String,String> read(SharedPreferences p, String key) {
        Set<String> encoded = p.getStringSet(key, Collections.emptySet());
        if (encoded == null || encoded.size() > MAX_RULES)
            throw new IllegalStateException("Invalid saved content preferences");
        Map<String,String> result = new LinkedHashMap<>();
        for (String rule : encoded) {
            String id = FeedMuteRules.ruleId(rule), name = FeedMuteRules.ruleName(rule);
            // Reject duplicate IDs instead of depending on unordered Set iteration.
            if (id == null || name == null || result.put(id, name) != null)
                throw new IllegalStateException("Invalid saved content preferences");
        }
        return result;
    }
    private static Set<String> encode(Map<String,String> values) {
        Set<String> encoded = new LinkedHashSet<>();
        for (Map.Entry<String,String> value : values.entrySet())
            encoded.add(FeedMuteRules.rule(value.getKey(), value.getValue()));
        return encoded;
    }
    static synchronized Snapshot snapshot(Context context, String owner) {
        if (FeedMuteRules.id(owner) == null || uncertainOwners.contains(owner)) return invalid();
        try {
            SharedPreferences p = prefs(context);
            return p == null ? invalid()
                : new Snapshot(true, owner, read(p, "hidden_" + owner), read(p, "story_hidden_" + owner));
        } catch (RuntimeException ignored) { storyPolicies.remove(owner); feedPolicies.remove(owner); return invalid(); }
    }
    static synchronized boolean restartRequired(String owner) { return uncertainOwners.contains(owner); }
    /** A broken Story key must not disable otherwise valid pre-existing feed exclusions. */
    static synchronized Map<String,String> feedHidden(Context context, String owner) {
        if (FeedMuteRules.id(owner) == null) return Collections.emptyMap();
        if (uncertainOwners.contains(owner))
            return confirmedFeedBeforeFailure.getOrDefault(owner, Collections.emptyMap());
        try {
            SharedPreferences p = prefs(context);
            return p == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(read(p, "hidden_" + owner));
        } catch (RuntimeException ignored) { feedPolicies.remove(owner); return Collections.emptyMap(); }
    }
    static synchronized Set<String> hiddenIds(String owner, Target target) {
        if (target == Target.FEED)
            return Collections.unmodifiableSet(new HashSet<>(feedHidden(null, owner).keySet()));
        Snapshot s = snapshot(null, owner);
        if (!s.valid || target == null) return Collections.emptySet();
        Set<String> ids = new HashSet<>(target == Target.STORY ? s.stories.keySet() : s.feed.keySet());
        if (target == Target.BOTH) ids.retainAll(s.stories.keySet());
        return Collections.unmodifiableSet(ids);
    }
    /** Hot native Story-item path. Only this class writes the account-scoped preference keys. */
    static synchronized boolean hidesStory(String owner, String author) {
        if (FeedMuteRules.id(owner) == null || FeedMuteRules.id(author) == null
                || uncertainOwners.contains(owner)) return true;
        try {
            SharedPreferences p = prefs(null);
            if (p == null) return true;
            ContentPolicy policy = storyPolicies.get(owner);
            if (policy == null || policy.store != p) {
                policy = new ContentPolicy(p, read(p, "story_hidden_" + owner).keySet());
                storyPolicies.put(owner, policy);
                while (storyPolicies.size() > 8) storyPolicies.remove(storyPolicies.keySet().iterator().next());
            }
            return policy.ids.contains(author);
        } catch (RuntimeException ignored) {
            storyPolicies.remove(owner);
            return true;
        }
    }
    /** Proven main-feed cache rows only; a missing account/store is never a global fallback. */
    static synchronized boolean hidesFeed(String owner, String author) {
        if (FeedMuteRules.id(author) == null) return true;
        Set<String> policy = feedPolicyIds(owner);
        return policy == null || policy.contains(author);
    }
    /** One immutable response policy, or null when no confirmed feed policy can be read. */
    static synchronized Set<String> feedPolicyIds(String owner) {
        if (FeedMuteRules.id(owner) == null) return null;
        if (uncertainOwners.contains(owner)) {
            Map<String,String> confirmed = confirmedFeedBeforeFailure.get(owner);
            return confirmed == null ? null : Collections.unmodifiableSet(new HashSet<>(confirmed.keySet()));
        }
        try {
            SharedPreferences p = prefs(null);
            if (p == null) return null;
            ContentPolicy policy = feedPolicies.get(owner);
            if (policy == null || policy.store != p) {
                policy = new ContentPolicy(p, read(p, "hidden_" + owner).keySet());
                feedPolicies.put(owner, policy);
                while (feedPolicies.size() > 8) feedPolicies.remove(feedPolicies.keySet().iterator().next());
            }
            return policy.ids;
        } catch (RuntimeException ignored) {
            feedPolicies.remove(owner);
            return null;
        }
    }
    static synchronized boolean set(Context context, String owner, String id, String name,
                                    Target target, boolean hide) {
        String normalizedName = FeedMuteRules.name(name);
        if (FeedMuteRules.id(owner) == null || FeedMuteRules.id(id) == null || target == null
                || (hide && normalizedName == null) || uncertainOwners.contains(owner)) return false;
        try {
            SharedPreferences p = prefs(context);
            if (p == null) return false;
            // Read both before making an editor. A failed read must never overwrite saved choices.
            Map<String,String> previousFeed = read(p, "hidden_" + owner);
            Map<String,String> previousStories = read(p, "story_hidden_" + owner);
            Map<String,String> feed = new LinkedHashMap<>(previousFeed);
            Map<String,String> stories = new LinkedHashMap<>(previousStories);
            if (target != Target.STORY && !change(feed, id, normalizedName, hide)) return false;
            if (target != Target.FEED && !change(stories, id, normalizedName, hide)) return false;
            ReplaceResult result = commitMaps(p, owner, previousFeed, previousStories, feed, stories);
            return result == ReplaceResult.APPLIED || result == ReplaceResult.UNCHANGED;
        } catch (RuntimeException ignored) { return false; }
    }

    /**
     * Replace only this owner's two maps after a reviewed snapshot. The session
     * is checked by the owning UI immediately before this synchronous operation.
     * Comparison and both-key commit share this store's lock with individual edits.
     */
    static synchronized ReplaceResult replace(Context context, String owner, Snapshot expected,
                                              Map<String,String> feed, Map<String,String> stories) {
        if (FeedMuteRules.id(owner) == null || expected == null || !expected.valid
                || !owner.equals(expected.owner) || !validReplacement(feed) || !validReplacement(stories))
            return ReplaceResult.INVALID;
        if (uncertainOwners.contains(owner)) return ReplaceResult.RESTART_REQUIRED;
        try {
            SharedPreferences p = prefs(context);
            if (p == null) return ReplaceResult.STORAGE_FAILED;
            Map<String,String> previousFeed = read(p, "hidden_" + owner);
            Map<String,String> previousStories = read(p, "story_hidden_" + owner);
            if (!previousFeed.equals(expected.feed) || !previousStories.equals(expected.stories))
                return ReplaceResult.STALE;
            // Copy before the editor exists; a caller cannot mutate a map while
            // the transaction is committing or its rollback is being verified.
            Map<String,String> nextFeed = new LinkedHashMap<>(feed);
            Map<String,String> nextStories = new LinkedHashMap<>(stories);
            if (!validReplacement(nextFeed) || !validReplacement(nextStories)) return ReplaceResult.INVALID;
            return commitMaps(p, owner, previousFeed, previousStories, nextFeed, nextStories);
        } catch (RuntimeException ignored) { return ReplaceResult.STORAGE_FAILED; }
    }

    private static boolean validReplacement(Map<String,String> values) {
        if (values == null || values.size() > MAX_RULES) return false;
        for (Map.Entry<String,String> entry : values.entrySet()) {
            String id = entry.getKey(), name = entry.getValue();
            if (FeedMuteRules.id(id) == null || name == null || !name.equals(FeedMuteRules.name(name)))
                return false;
        }
        return true;
    }

    private static ReplaceResult commitMaps(SharedPreferences p, String owner,
                                            Map<String,String> previousFeed, Map<String,String> previousStories,
                                            Map<String,String> feed, Map<String,String> stories) {
        if (feed.equals(previousFeed) && stories.equals(previousStories)) return ReplaceResult.UNCHANGED;
        // BOTH is derived, never a third stored flag. Both maps share one transaction.
        storyPolicies.remove(owner);
        feedPolicies.remove(owner);
        try {
            if (write(p, owner, feed, stories)) return ReplaceResult.APPLIED;
        } catch (RuntimeException ignored) { /* a thrown commit can also have changed memory */ }
        // Android commit(false) can still update the in-process preference map.
        // Restore both prior maps; if that cannot be confirmed, require a process restart.
        uncertainOwners.add(owner);
        confirmedFeedBeforeFailure.put(owner, Collections.unmodifiableMap(new LinkedHashMap<>(previousFeed)));
        try {
            if (write(p, owner, previousFeed, previousStories)) {
                uncertainOwners.remove(owner);
                confirmedFeedBeforeFailure.remove(owner);
                return ReplaceResult.STORAGE_FAILED;
            }
        } catch (RuntimeException ignored) { /* keep this owner's selections unavailable */ }
        return ReplaceResult.RESTART_REQUIRED;
    }
    private static boolean change(Map<String,String> values, String id, String name, boolean hide) {
        if (hide) {
            if (values.size() >= MAX_RULES && !values.containsKey(id)) return false;
            values.put(id, name);
        } else values.remove(id);
        return true;
    }
    private static boolean write(SharedPreferences p, String owner,
                                 Map<String,String> feed, Map<String,String> stories) {
        return p.edit().putStringSet("hidden_" + owner, encode(feed))
            .putStringSet("story_hidden_" + owner, encode(stories)).commit();
    }
}
