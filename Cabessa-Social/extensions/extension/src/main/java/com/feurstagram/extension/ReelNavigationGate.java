package com.feurstagram.extension;

/** Global native Clips viewer boundary, independent of an owned social sheet. */
public final class ReelNavigationGate {
    private ReelNavigationGate() {}

    /** Also called by native prefetch: never launch UI or emit repeated notices. */
    public static boolean blocksNativeViewer() { return Config.isReelsBlocked(); }
}
