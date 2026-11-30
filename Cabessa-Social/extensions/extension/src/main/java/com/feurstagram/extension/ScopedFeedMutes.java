package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;

/** Local selections are isolated by authenticated account ID. Never writes an Instagram relationship. */
final class ScopedFeedMutes {
    private static final String PREFS = "cabessa_feed_exclusions_v2";
    private static final int MAX_RULES = 10000;
    private ScopedFeedMutes() {}
    private static SharedPreferences prefs(Context supplied) {
        Context context = supplied != null ? supplied : Config.getAppContext();
        if (context == null) return null;
        Context app = context.getApplicationContext();
        return (app != null ? app : context).getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    private static String key(String owner) {
        return FeedMuteRules.id(owner) == null ? null : "hidden_" + owner;
    }
    private static Map<String,String> read(SharedPreferences p,String key) {
        Map<String,String> result=new LinkedHashMap<>();
        for(String rule:p.getStringSet(key,Collections.emptySet())) {
            String id=FeedMuteRules.ruleId(rule),name=FeedMuteRules.ruleName(rule);
            if(id==null||name==null||result.size()>=MAX_RULES)
                throw new IllegalStateException("Invalid saved feed preferences");
            result.put(id,name);
        }
        return result;
    }
    static synchronized Map<String,String> hidden(Context context,String owner) {
        String key=key(owner);
        if(key==null)return Collections.emptyMap();
        try {
            SharedPreferences p=prefs(context);
            return p==null?Collections.emptyMap():read(p,key);
        }catch(RuntimeException ignored){return Collections.emptyMap();}
    }
    static synchronized Set<String> hiddenIds(String owner) {
        return new HashSet<>(hidden(null,owner).keySet());
    }
    static synchronized boolean set(Context context,String owner,String id,String name,boolean hide) {
        String key = key(owner);
        if (key == null || FeedMuteRules.id(id) == null || (hide && FeedMuteRules.name(name) == null)) return false;
        try {
            SharedPreferences p = prefs(context);
            if (p == null) return false;
            // A failed read must never be mistaken for an empty list and overwrite it.
            Map<String,String> next = read(p,key);
            if (hide) {
                if (next.size() >= MAX_RULES && !next.containsKey(id)) return false;
                next.put(id,FeedMuteRules.name(name));
            } else next.remove(id);
            Set<String> encoded = new LinkedHashSet<>();
            for (Map.Entry<String,String> entry : next.entrySet()) encoded.add(FeedMuteRules.rule(entry.getKey(),entry.getValue()));
            return p.edit().putStringSet(key,encoded).commit();
        } catch (RuntimeException ignored) { return false; }
    }
}
