package com.feurstagram.extension;

/** Adapter inherits the native callback base at patch time. */
public final class ReelActionCallback {
    private final ReelSocialController controller;
    private final ReelSocialState.Ticket ticket;
    ReelActionCallback(ReelSocialController controller,ReelSocialState.Ticket ticket){
        this.controller=controller;this.ticket=ticket;
    }
    public void success(Object response){controller.result(ticket,response,true);}
    public void failure(Object ignored){controller.result(ticket,null,false);}
}
