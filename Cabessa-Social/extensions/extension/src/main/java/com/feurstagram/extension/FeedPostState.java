package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;

/** Explicit, account-scoped viewed marks; no remote tracking or relationship change. */
final class FeedPostState {
    private static final String PREFS="cabessa_viewed_posts_v1",FILTER="!hide_viewed";
    static final int MAX=10000;
    private FeedPostState(){}
    static final class Snapshot {
        final boolean valid,hideViewed;
        final Set<String> viewed;
        Snapshot(boolean valid,boolean hideViewed,Set<String> viewed){
            this.valid=valid;this.hideViewed=hideViewed;this.viewed=Collections.unmodifiableSet(new HashSet<>(viewed));
        }
        boolean hides(String key){return valid&&hideViewed&&key!=null&&viewed.contains(key);}
    }
    private static SharedPreferences prefs(Context supplied){
        Context c=supplied!=null?supplied:Config.getAppContext();if(c==null)return null;
        Context app=c.getApplicationContext();return (app==null?c:app).getSharedPreferences(PREFS,Context.MODE_PRIVATE);
    }
    private static String key(String owner){return FeedMuteRules.id(owner)==null?null:"account_"+owner;}
    private static Set<String> read(SharedPreferences p,String key){
        Set<String> raw=new LinkedHashSet<>(p.getStringSet(key,Collections.emptySet()));
        if(raw.size()-(raw.contains(FILTER)?1:0)>MAX)throw new IllegalStateException("History exceeds capacity");
        for(String item:raw)if(!FILTER.equals(item)&&!FeedPostKey.valid(item))throw new IllegalStateException("Invalid history");
        return raw;
    }
    static synchronized Snapshot snapshot(Context c,String owner){
        try{
            String key=key(owner);SharedPreferences p=prefs(c);
            if(key==null||p==null)throw new IllegalStateException("Unknown account");
            Set<String> items=read(p,key);boolean hide=items.remove(FILTER);
            return new Snapshot(true,hide,items);
        }catch(RuntimeException e){return new Snapshot(false,false,Collections.emptySet());}
    }
    static synchronized boolean mark(Context c,String owner,String post,boolean viewed){
        return FeedPostKey.valid(post)&&update(c,owner,post,viewed);
    }
    static synchronized boolean setFilter(Context c,String owner,boolean enabled){return update(c,owner,FILTER,enabled);}
    private static boolean update(Context c,String owner,String item,boolean enabled){
        String key=key(owner);if(key==null)return false;
        try{
            SharedPreferences p=prefs(c);if(p==null)return false;Set<String> next=read(p,key);
            if(enabled){
                int count=next.size()-(next.contains(FILTER)?1:0);
                if(!FILTER.equals(item)&&!next.contains(item)&&count>=MAX)return false;
                next.add(item);
            }else next.remove(item);
            return p.edit().putStringSet(key,next).commit();
        }catch(RuntimeException e){return false;}
    }
}
