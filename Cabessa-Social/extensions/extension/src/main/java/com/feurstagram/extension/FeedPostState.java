package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;

/** Explicit, account-scoped viewed marks; no remote tracking or relationship change. */
final class FeedPostState {
    private static final String PREFS="cabessa_viewed_posts_v1",FILTER="!hide_viewed";
    static final int MAX=10000;
    private static final Map<String,Snapshot> uncertainOwners=new HashMap<>();
    private static final Map<String,Policy> policies=new LinkedHashMap<>(8,.75f,true);
    private static final class Policy {
        final SharedPreferences store;final Snapshot snapshot;
        Policy(SharedPreferences store,Snapshot snapshot){this.store=store;this.snapshot=snapshot;}
    }
    private FeedPostState(){}
    static final class Snapshot {
        final boolean valid,hideViewed,confirmed;
        final Set<String> viewed;
        Snapshot(boolean valid,boolean hideViewed,Set<String> viewed,boolean confirmed){
            this.valid=valid;this.hideViewed=hideViewed;this.confirmed=confirmed;
            this.viewed=Collections.unmodifiableSet(new HashSet<>(viewed));
        }
        // valid means writable/readable storage. A quarantined snapshot can still
        // carry the last confirmed effective policy, never the failed memory edit.
        // Called only for a recognized main-feed candidate. Unknown storage must
        // not turn a saved hide rule into an empty/visible preference set.
        boolean hides(String key){return !confirmed||(hideViewed&&key!=null&&viewed.contains(key));}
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
            String key=key(owner);if(key==null)throw new IllegalStateException("Unknown account");
            Snapshot confirmed=uncertainOwners.get(owner);if(confirmed!=null)return confirmed;
            SharedPreferences p=prefs(c);if(p==null)throw new IllegalStateException("Unknown store");
            return from(read(p,key),true);
        }catch(RuntimeException e){
            policies.remove(owner);
            return new Snapshot(false,false,Collections.emptySet(),false);
        }
    }
    static synchronized boolean restartRequired(String owner){return uncertainOwners.containsKey(owner);}
    /** Only for proven native main-feed candidates, where unknown storage denies delivery. */
    static synchronized boolean hidesCached(String owner,String post){
        if(key(owner)==null||!FeedPostKey.valid(post))return true;
        Snapshot confirmed=uncertainOwners.get(owner);if(confirmed!=null)return confirmed.hides(post);
        try{
            SharedPreferences p=prefs(null);if(p==null)return true;
            Policy policy=policies.get(owner);
            if(policy==null||policy.store!=p){
                policy=new Policy(p,from(read(p,key(owner)),true));policies.put(owner,policy);
                while(policies.size()>8)policies.remove(policies.keySet().iterator().next());
            }
            return policy.snapshot.hides(post);
        }catch(RuntimeException ignored){policies.remove(owner);return true;}
    }
    private static Snapshot from(Set<String> encoded,boolean valid){
        Set<String> items=new LinkedHashSet<>(encoded);boolean hide=items.remove(FILTER);
        return new Snapshot(valid,hide,items,true);
    }
    static synchronized boolean mark(Context c,String owner,String post,boolean viewed){
        return FeedPostKey.valid(post)&&update(c,owner,post,viewed);
    }
    static synchronized boolean setFilter(Context c,String owner,boolean enabled){return update(c,owner,FILTER,enabled);}
    private static boolean update(Context c,String owner,String item,boolean enabled){
        String key=key(owner);if(key==null||uncertainOwners.containsKey(owner))return false;
        SharedPreferences p=null;Set<String> previous=null;boolean attempted=false;
        try{
            p=prefs(c);if(p==null)return false;previous=read(p,key);Set<String> next=new LinkedHashSet<>(previous);
            if(enabled){
                int count=next.size()-(next.contains(FILTER)?1:0);
                if(!FILTER.equals(item)&&!next.contains(item)&&count>=MAX)return false;
                next.add(item);
            }else next.remove(item);
            if(next.equals(previous))return true;
            SharedPreferences.Editor edit=p.edit().putStringSet(key,next);
            attempted=true;
            policies.remove(owner);
            if(edit.commit())return true;
        }catch(RuntimeException ignored){ /* commit may already have changed Android's memory map */ }
        if(attempted){
            uncertainOwners.put(owner,from(previous,false));
            try{
                if(p.edit().putStringSet(key,new LinkedHashSet<>(previous)).commit())uncertainOwners.remove(owner);
            }catch(RuntimeException ignored){ /* preserve confirmed policy and disable edits until restart */ }
        }
        return false;
    }
}
