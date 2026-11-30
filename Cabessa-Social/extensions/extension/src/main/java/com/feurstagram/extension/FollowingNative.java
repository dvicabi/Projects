package com.feurstagram.extension;

import android.app.Activity;
import java.util.List;

/** Patch-time bridges resolved against the exact supported Instagram APK.
 * No token/password access and no standalone HTTP client. */
public final class FollowingNative {
    private FollowingNative() {}
    public static Object session(Activity activity){return null;}
    public static String owner(Object session){return null;}
    public static Object fetch(Object session,String path,String cursor,FollowingCallback callback){return null;}
    public static void cancel(Object request){}
    public static List<?> users(Object response){return null;}
    public static String cursor(Object response){return null;}
    public static String id(Object user){return null;}
    public static String username(Object user){return null;}
}
