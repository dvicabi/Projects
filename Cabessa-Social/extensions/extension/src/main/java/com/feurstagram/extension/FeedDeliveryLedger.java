package com.feurstagram.extension;

import java.util.LinkedHashMap;
import java.util.Map;

/** Delivery evidence only; fetching is never counted as viewing. */
final class FeedDeliveryLedger {
    private static final int MAX=6000;
    private static final Map<String,String> delivered=new LinkedHashMap<>(64,.75f,true);
    private FeedDeliveryLedger(){}
    static synchronized void remember(String owner,String key,String author){
        if(FeedMuteRules.id(owner)==null||FeedMuteRules.id(author)==null||!FeedPostKey.valid(key)||!key.endsWith("_"+author))return;
        delivered.put(owner+"/"+key,author);
        while(delivered.size()>MAX)delivered.remove(delivered.keySet().iterator().next());
    }
    static synchronized boolean matches(String owner,String key,String author){
        return FeedMuteRules.id(owner)!=null&&FeedMuteRules.id(author)!=null&&FeedPostKey.valid(key)
            &&author.equals(delivered.get(owner+"/"+key));
    }
}
