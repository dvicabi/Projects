package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;

/** User-selected local review exclusions. Never changes an Instagram relationship. */
final class RelationshipExclusions {
    static final String PREFS="cabessa_relationship_exclusions_v1";
    static final int MAX_RULES=1000;
    private static final Set<String> uncertain=new HashSet<>();
    private RelationshipExclusions(){}
    static final class Snapshot {
        final boolean valid;
        final Map<String,String> entries;
        Snapshot(boolean valid,Map<String,String> values){
            this.valid=valid;entries=Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }
        boolean contains(String id){return valid&&entries.containsKey(id);}
    }
    private static Snapshot invalid(){return new Snapshot(false,Collections.emptyMap());}
    private static SharedPreferences prefs(Context c){
        if(c==null)return null;
        Context app=c.getApplicationContext();
        return (app==null?c:app).getSharedPreferences(PREFS,Context.MODE_PRIVATE);
    }
    private static Map<String,String> read(SharedPreferences p,String owner){
        Set<String> raw=p.getStringSet("keep_"+owner,Collections.emptySet());
        if(raw==null||raw.size()>MAX_RULES)throw new IllegalStateException("Invalid saved exclusions");
        Map<String,String> out=new TreeMap<>();
        for(String rule:raw){
            String id=FeedMuteRules.ruleId(rule),name=FeedMuteRules.ruleName(rule);
            if(id==null||name==null||!rule.equals(FeedMuteRules.rule(id,name))||out.put(id,name)!=null)
                throw new IllegalStateException("Invalid saved exclusion");
        }
        return out;
    }
    private static boolean write(SharedPreferences p,String owner,Map<String,String> values){
        Set<String> encoded=new LinkedHashSet<>();
        for(Map.Entry<String,String> e:values.entrySet())encoded.add(FeedMuteRules.rule(e.getKey(),e.getValue()));
        return p.edit().putStringSet("keep_"+owner,encoded).commit();
    }
    static synchronized Snapshot snapshot(Context c,String owner){
        if(FeedMuteRules.id(owner)==null||uncertain.contains(owner))return invalid();
        try{
            SharedPreferences p=prefs(c);
            return p==null?invalid():new Snapshot(true,read(p,owner));
        }catch(RuntimeException error){return invalid();}
    }
    static synchronized boolean set(Context c,String owner,String id,String username,boolean keep){
        String name=FeedMuteRules.name(username);
        if(FeedMuteRules.id(owner)==null||FeedMuteRules.id(id)==null||owner.equals(id)||
                (keep&&name==null)||uncertain.contains(owner))return false;
        try{
            SharedPreferences p=prefs(c);
            if(p==null)return false;
            Map<String,String> before=read(p,owner),after=new LinkedHashMap<>(before);
            if(keep){
                if(after.size()>=MAX_RULES&&!after.containsKey(id))return false;
                after.put(id,name);
            }else after.remove(id);
            if(after.equals(before))return true;
            try{
                if(write(p,owner,after))return true;
            }catch(RuntimeException ignored){}
            // commit(false) may still update Android's in-process state.
            uncertain.add(owner);
            try{if(write(p,owner,before))uncertain.remove(owner);}catch(RuntimeException ignored){}
            return false;
        }catch(RuntimeException error){return false;}
    }
}
