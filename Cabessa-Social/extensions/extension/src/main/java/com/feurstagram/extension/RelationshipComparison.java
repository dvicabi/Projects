package com.feurstagram.extension;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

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
    /** Immutable sorted categories for one completed comparison. Search never re-sorts. */
    static final class Index {
        private final Map<Mode,List<FollowingDirectory.Account>> groups;
        private Index(Map<Mode,List<FollowingDirectory.Account>> source){
            groups=new EnumMap<>(Mode.class);
            for(Mode mode:Mode.values())groups.put(mode,Collections.unmodifiableList(new ArrayList<>(source.get(mode))));
        }
        int count(Mode mode){return mode==null?0:groups.get(mode).size();}
        List<FollowingDirectory.Account> search(Mode mode,String query){
            if(mode==null)return Collections.emptyList();
            String q=query==null?"":query.trim().toLowerCase(Locale.ROOT);
            if(q.startsWith("@"))q=q.substring(1);
            List<FollowingDirectory.Account> source=groups.get(mode);
            if(q.isEmpty())return source;
            List<FollowingDirectory.Account> result=new ArrayList<>();
            for(FollowingDirectory.Account account:source)if(account.name.contains(q))result.add(account);
            return result;
        }
    }
    static Index index(FollowingDirectory following,FollowingDirectory followers){
        if(!ready(following,followers))return null;
        Map<Mode,List<FollowingDirectory.Account>> groups=new EnumMap<>(Mode.class);
        for(Mode mode:Mode.values())groups.put(mode,new ArrayList<>());
        for(FollowingDirectory.Account account:following.search("")){
            groups.get(followers.contains(account.id)?Mode.MUTUAL:Mode.NOT_FOLLOWING_BACK).add(account);
        }
        for(FollowingDirectory.Account account:followers.search("")){
            if(!following.contains(account.id))groups.get(Mode.NOT_FOLLOWED_BACK).add(account);
        }
        return new Index(groups);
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
