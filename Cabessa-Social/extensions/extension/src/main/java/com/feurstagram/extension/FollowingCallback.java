package com.feurstagram.extension;

import java.lang.ref.WeakReference;

/** Native request callback superclass and exact override names are supplied at patch time. */
public class FollowingCallback {
    private final WeakReference<FollowingAccountLoader> loader;
    private final long ticket;
    FollowingCallback(FollowingAccountLoader loader,long ticket){this.loader=new WeakReference<>(loader);this.ticket=ticket;}
    public void success(Object response){FollowingAccountLoader current=loader.get();if(current!=null)current.success(ticket,response);}
    public void failure(Object ignored){FollowingAccountLoader current=loader.get();if(current!=null)current.failure(ticket);}
}
