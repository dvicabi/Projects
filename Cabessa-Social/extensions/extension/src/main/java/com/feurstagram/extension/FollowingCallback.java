package com.feurstagram.extension;

/** Native request callback superclass and exact override names are supplied at patch time. */
public class FollowingCallback {
    private final FollowingAccountLoader loader;
    private final long ticket;
    FollowingCallback(FollowingAccountLoader loader,long ticket){this.loader=loader;this.ticket=ticket;}
    public void success(Object response){loader.success(ticket,response);}
    public void failure(Object ignored){loader.failure(ticket);}
}
