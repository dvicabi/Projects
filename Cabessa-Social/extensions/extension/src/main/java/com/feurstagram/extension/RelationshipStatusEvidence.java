package com.feurstagram.extension;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/** Only explicit, nonduplicated JSON booleans from the exact callback object count.
 * Short-lived, weak, bounded evidence; never stores IDs, credentials or responses on disk. */
public final class RelationshipStatusEvidence {
    private static final int MAX=256;
    private static final List<Entry> entries=new ArrayList<>();
    private static volatile long active;
    private static long sequence;
    private RelationshipStatusEvidence(){}
    static final class Result {
        final boolean following,followedBy;
        Result(boolean following,boolean followedBy){this.following=following;this.followedBy=followedBy;}
    }
    private static final class Entry {
        final WeakReference<Object> model;
        Boolean following,followedBy;
        boolean followingSeen,followedBySeen,invalid;
        Entry(Object model){this.model=new WeakReference<>(model);}
    }
    static synchronized long begin(){
        if(active!=0)return 0;
        entries.clear();if(++sequence==0)sequence++;
        active=sequence;return active;
    }
    static boolean interested(String key){
        return active!=0&&("following".equals(key)||"followed_by".equals(key));
    }
    public static void observe(Object model,String key,Object token){
        if(model==null||!interested(key))return;
        synchronized(RelationshipStatusEvidence.class){
            if(!interested(key))return;
            entries.removeIf(e->e.model.get()==null);
            Entry entry=null;
            for(Entry e:entries)if(e.model.get()==model){entry=e;break;}
            // If the bounded registry fills, do not evict a potentially relevant model
            // and reconstruct it from a later field. The whole request fails closed.
            if(entry==null){
                if(entries.size()>=MAX){cancel(active);return;}
                entry=new Entry(model);entries.add(entry);
            }
            String name=token instanceof Enum<?>?((Enum<?>)token).name():null;
            Boolean value="VALUE_TRUE".equals(name)?Boolean.TRUE:"VALUE_FALSE".equals(name)?Boolean.FALSE:null;
            if("following".equals(key)){
                if(entry.followingSeen)entry.invalid=true;
                entry.followingSeen=true;entry.following=value;
            }else{
                if(entry.followedBySeen)entry.invalid=true;
                entry.followedBySeen=true;entry.followedBy=value;
            }
            if(value==null)entry.invalid=true;
        }
    }
    static synchronized Result take(long ticket,Object model){
        if(ticket==0||active!=ticket)return null;
        if(model==null){cancel(ticket);return null;}
        Result result=null;
        for(Entry e:entries){
            if(e.model.get()==model&&!e.invalid&&e.followingSeen&&e.followedBySeen
                    &&e.following!=null&&e.followedBy!=null){
                result=new Result(e.following,e.followedBy);break;
            }
        }
        cancel(ticket);return result;
    }
    static synchronized void invalidate(){cancel(active);}
    static synchronized void cancel(long ticket){
        if(ticket!=0&&active==ticket){active=0;entries.clear();}
    }
}
