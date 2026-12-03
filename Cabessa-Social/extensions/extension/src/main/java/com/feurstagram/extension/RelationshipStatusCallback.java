package com.feurstagram.extension;

import java.lang.ref.WeakReference;

/** Native superclass and callbacks supplied by the verified bytecode patch. */
public class RelationshipStatusCallback {
    private final WeakReference<RelationshipStatusCheck> check;
    private final long ticket;
    RelationshipStatusCallback(RelationshipStatusCheck check,long ticket){
        this.check=new WeakReference<>(check);this.ticket=ticket;
    }
    public void success(Object response){
        RelationshipStatusCheck current=check.get();
        if(current!=null)current.success(ticket,response);
    }
    public void failure(Object ignored){
        RelationshipStatusCheck current=check.get();
        if(current!=null)current.failure(ticket);
    }
}
