package com.feurstagram.extension;

/** Canonical permalink, never the signed CDN URL. */
final class ReelDetails {
    private ReelDetails(){}
    static String author(String value){return FeedMuteRules.name(value);}
    static String code(String value){return value!=null&&value.matches("[A-Za-z0-9_-]{1,32}")?value:null;}
    static String shareUrl(String value){String code=code(value);return code==null?null:"https://www.instagram.com/reel/"+code+"/";}
}
