package com.feurstagram.extension;

/** Patch-time native bridges. No separate network client or access to authentication secrets. */
public final class RelationshipStatusNative {
    private RelationshipStatusNative(){}
    public static boolean allowed(String actualOwner,String expectedOwner,String target){
        return FeedMuteRules.id(actualOwner)!=null&&actualOwner.equals(expectedOwner)
                &&FeedMuteRules.id(target)!=null&&!actualOwner.equals(target);
    }
    public static Object request(Object session,String owner,String target,RelationshipStatusCallback callback){return null;}
    public static boolean acknowledged(Object response){return false;}
    public static Object token(Object parser){return null;}

    /** Invoked before the existing friendship parser handles a field. Read-only observation. */
    public static void observeParsed(Object response,String key,Object parser){
        if(!RelationshipStatusEvidence.interested(key))return;
        Object current=null;
        try{current=token(parser);}catch(RuntimeException|LinkageError ignored){}
        try{RelationshipStatusEvidence.observe(response,key,current);}
        catch(RuntimeException|LinkageError ignored){RelationshipStatusEvidence.invalidate();}
    }
}
