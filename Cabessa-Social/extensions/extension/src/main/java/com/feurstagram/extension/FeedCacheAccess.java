package com.feurstagram.extension;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Rechecks current local policy when the native main feed delivers retained media. */
public final class FeedCacheAccess {
    static final int MAX_ROWS=10000;
    private FeedCacheAccess(){}

    private static String owner(Object session){return FeedMuteRules.id(FollowingNative.owner(session));}

    /** Non-media native rows keep their native behavior. No access counts as viewing. */
    public static boolean hide(Object session,Object row){
        try{
            Object media=FeedCacheNative.media(row);if(media==null)return false;
            String account=owner(session),author=FeedMuteRules.id(NativePostInfo.authorId(media));
            String post=FeedPostKey.of(NativePostInfo.mediaId(media),author);
            if(account==null||author==null||post==null||Block.isReelMedia(media))return true;
            if(ScopedContentMutes.hidesFeed(account,author)||FeedPostState.hidesCached(account,post))return true;
            // The session can end while the policy is read. Never fall back to a
            // last-resumed Activity or another logged-in account for this row.
            if(!account.equals(owner(session)))return true;
            FeedDeliveryLedger.remember(account,post,author);
            return false;
        }catch(RuntimeException|LinkageError ignored){return true;}
    }

    /** Preserve native ordering and never mutate the retained cache collection. */
    public static List<?> filter(Object session,List<?> rows){
        if(rows==null)return Collections.emptyList();
        try{
            if(rows.size()>MAX_ROWS)return Collections.emptyList();
            String account=owner(session);List<Object> kept=new ArrayList<>(rows.size());
            int count=0;boolean changed=false;
            for(Object row:rows){
                if(++count>MAX_ROWS)return Collections.emptyList();
                if(hide(session,row))changed=true;else kept.add(row);
            }
            if(!Objects.equals(account,owner(session)))return Collections.emptyList();
            return changed?kept:rows;
        }catch(RuntimeException|LinkageError ignored){return Collections.emptyList();}
    }
}
