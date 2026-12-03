package com.feurstagram.extension;

import java.util.List;

/** Exact native nullable page metadata; missing data must never mean a complete directory. */
public final class FollowingPageNative {
    private FollowingPageNative() {}
    public static boolean acknowledged(Object response){return false;}
    public static List<?> rawUsers(Object response){return null;}
    public static Boolean hasMore(Object response){return null;}

    public static boolean valid(Object response){
        if(!acknowledged(response))return false;
        List<?> users=rawUsers(response);
        return users!=null&&users.size()<=FollowingDirectory.MAX_PAGE_ACCOUNTS
                &&paginationValid(hasMore(response),FollowingNative.cursor(response));
    }

    static boolean validCursor(String value){
        if(value==null||value.isEmpty()||value.length()>4096||value.trim().isEmpty())return false;
        for(int i=0;i<value.length();i++)if(Character.isISOControl(value.charAt(i)))return false;
        return true;
    }

    /** Explicit exhaustion and continuation must not contradict each other. */
    static boolean paginationValid(Boolean hasMore,String cursor){
        if(hasMore==null)return false;
        return hasMore?validCursor(cursor):cursor==null||cursor.isEmpty();
    }

    /** Select the native module only for the signed-in owner's exact unfiltered route. */
    public static String requestModule(String owner,String path){
        String id=FeedMuteRules.id(owner);
        if(id==null)return null;
        if(("friendships/"+id+"/following/").equals(path))return "subscription_notification_management_page";
        if(("friendships/"+id+"/followers/").equals(path))return "reel_viewer_settings_page";
        return null;
    }

    /** The bridge may only request the signed-in owner's unfiltered directory. */
    public static boolean requestAllowed(String owner,String path,String cursor){
        return requestModule(owner,path)!=null&&(cursor==null||validCursor(cursor));
    }
}
