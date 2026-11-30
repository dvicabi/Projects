package com.feurstagram.extension;

/** Patch-time accessors for the selected native media only. */
public final class NativePostInfo {
    private NativePostInfo(){}
    public static String mediaId(Object media){return null;}
    public static String authorId(Object media){return null;}
    public static String authorName(Object media){return null;}
    public static String shortcode(Object media){return null;}
}
