package com.feurstagram.extension;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Read-only comparison of two explicitly completed, same-owner directories. */
final class RelationshipComparison {
    enum Mode { NOT_FOLLOWING_BACK, NOT_FOLLOWED_BACK, MUTUAL }
    private RelationshipComparison() {}
    static boolean ready(FollowingDirectory following, FollowingDirectory followers) {
        return following != null && followers != null && following.complete()
                && followers.complete() && !following.failed() && !followers.failed();
    }
    static List<FollowingDirectory.Account> select(FollowingDirectory following,
            FollowingDirectory followers, Mode mode, String query) {
        if (!ready(following, followers) || mode == null) return Collections.emptyList();
        List<FollowingDirectory.Account> result = new ArrayList<>();
        FollowingDirectory source = mode == Mode.NOT_FOLLOWED_BACK ? followers : following;
        for (FollowingDirectory.Account account : source.search(query)) {
            if (mode == Mode.NOT_FOLLOWING_BACK && !followers.contains(account.id)
                    || mode == Mode.NOT_FOLLOWED_BACK && !following.contains(account.id)
                    || mode == Mode.MUTUAL && followers.contains(account.id)) result.add(account);
        }
        return result;
    }
    static Mode relationship(FollowingDirectory following, FollowingDirectory followers, String id) {
        if (!ready(following, followers) || FeedMuteRules.id(id) == null) return null;
        boolean outgoing = following.contains(id), incoming = followers.contains(id);
        if (outgoing && incoming) return Mode.MUTUAL;
        if (outgoing) return Mode.NOT_FOLLOWING_BACK;
        if (incoming) return Mode.NOT_FOLLOWED_BACK;
        return null;
    }
}
