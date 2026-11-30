package com.feurstagram.extension;

/** Post identity includes the numeric author, never a mutable username. */
final class FeedPostKey {
    private FeedPostKey(){}
    static String of(String media,String author){
        if(FeedMuteRules.id(author)==null||media==null||media.length()>61)return null;
        String[] parts=media.split("_",-1);
        if(parts.length>2||FeedMuteRules.id(parts[0])==null)return null;
        if(parts.length==2&&!author.equals(parts[1]))return null;
        return parts[0]+"_"+author;
    }
    static boolean valid(String key){
        if(key==null)return false;
        int i=key.indexOf('_');
        return i>0&&key.equals(of(key,key.substring(i+1)));
    }
}
