package com.feurstagram.extension;

import java.lang.ref.WeakReference;

/** Native callback superclass and overrides are supplied at patch time. */
public class RelationshipUnfollowCallback {
    private final WeakReference<RelationshipUnfollow> controller;
    private final long ticket;
    RelationshipUnfollowCallback(RelationshipUnfollow controller,long ticket){
        this.controller=new WeakReference<>(controller);this.ticket=ticket;
    }
    public void success(Object response){
        RelationshipUnfollow c=controller.get();if(c!=null)c.success(ticket,response);
    }
    public void failure(Object ignored){
        RelationshipUnfollow c=controller.get();if(c!=null)c.failure(ticket);
    }
}
