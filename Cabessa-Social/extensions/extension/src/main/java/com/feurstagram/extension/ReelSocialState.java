package com.feurstagram.extension;

/** One selected Reel; no optimistic success and no automatic mutation retries. */
final class ReelSocialState {
    enum Action { LIKE, UNLIKE, SAVE, UNSAVE, COMMENTS, REPLIES, REPLIES_TAIL, CREATE_COMMENT, LIKE_COMMENT, UNLIKE_COMMENT }
    static final class Ticket {
        final long serial;
        final Action action;
        Ticket(long serial,Action action){this.serial=serial;this.action=action;}
    }
    private Boolean liked,saved;
    private Integer likes;
    private long serial;
    private Ticket pending;
    private boolean closed;
    ReelSocialState(Boolean liked,Boolean saved,Integer likes){
        this.liked=liked;this.saved=saved;this.likes=likes!=null&&likes>=0?likes:null;
    }
    Boolean liked(){return liked;}
    Boolean saved(){return saved;}
    Integer likes(){return likes;}
    boolean busy(){return pending!=null;}
    Ticket beginLike(){return liked==null?null:begin(liked?Action.UNLIKE:Action.LIKE);}
    Ticket beginSave(){return saved==null?null:begin(saved?Action.UNSAVE:Action.SAVE);}
    Ticket beginComments(){return begin(Action.COMMENTS);}
    Ticket begin(Action action){
        if(closed||pending!=null)return null;
        pending=new Ticket(++serial,action);return pending;
    }
    boolean finish(Ticket ticket,boolean confirmed){
        if(closed||ticket==null||pending!=ticket)return false;
        pending=null;
        switch(ticket.action){
            case LIKE: case UNLIKE:
                if(!confirmed){liked=null;likes=null;break;}
                liked=ticket.action==Action.LIKE;
                if(likes!=null)likes=liked?(int)Math.min((long)likes+1,Integer.MAX_VALUE):Math.max(0,likes-1);
                break;
            case SAVE: case UNSAVE:
                saved=confirmed?ticket.action==Action.SAVE:null;break;
            default: break;
        }
        return true;
    }
    /** A request that definitely never dispatched must not erase confirmed state. */
    boolean notSent(Ticket ticket){
        if(closed||ticket==null||pending!=ticket)return false;
        pending=null;return true;
    }
    void interrupt(){if(pending!=null)finish(pending,false);}
    void close(){interrupt();closed=true;}
}
