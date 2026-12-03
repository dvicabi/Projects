package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local, owner-scoped last two explicitly saved complete follower scans.
 * A missing ID is only absence from the later list, not proof of why it disappeared. */
final class RelationshipHistory {
    static final String PREFS="cabessa_relationship_history_v1";
    private static final int MAX=10000;
    private static final Set<String> uncertain=new HashSet<>();
    static final ExecutorService IO=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"CabessaRelationshipHistory");t.setDaemon(true);return t;
    });
    private RelationshipHistory(){}
    static final class Change {
        final String id,name;
        Change(String id,String name){this.id=id;this.name=name;}
    }
    static final class Record {
        final boolean valid;
        final long previousTime,latestTime;
        final Map<String,String> previous,latest;
        final List<Change> gained,missing;
        Record(boolean valid,long p,long l,Map<String,String> previous,Map<String,String> latest){
            this.valid=valid;previousTime=p;latestTime=l;
            this.previous=Collections.unmodifiableMap(new LinkedHashMap<>(previous));
            this.latest=Collections.unmodifiableMap(new LinkedHashMap<>(latest));
            gained=changes(this.latest,this.previous,valid&&p>0);
            missing=changes(this.previous,this.latest,valid&&p>0);
        }
        private static List<Change> changes(Map<String,String> from,Map<String,String> other,boolean compare){
            List<Change> result=new ArrayList<>();
            if(compare)for(Map.Entry<String,String> e:from.entrySet())
                if(!other.containsKey(e.getKey()))result.add(new Change(e.getKey(),e.getValue()));
            result.sort(Comparator.comparing((Change c)->c.name).thenComparing(c->c.id));
            return Collections.unmodifiableList(result);
        }
        List<Change> search(boolean newFollowers,String query){
            List<Change> source=newFollowers?gained:missing;
            String q=query==null?"":query.trim().toLowerCase(Locale.ROOT);
            if(q.startsWith("@"))q=q.substring(1);
            if(q.isEmpty())return source;
            List<Change> result=new ArrayList<>();
            for(Change change:source)if(change.name.contains(q))result.add(change);
            return result;
        }
    }
    private static Record empty(boolean valid){return new Record(valid,0,0,Collections.emptyMap(),Collections.emptyMap());}
    private static SharedPreferences prefs(Context c){
        if(c==null)return null;
        Context app=c.getApplicationContext();
        return (app==null?c:app).getSharedPreferences(PREFS,Context.MODE_PRIVATE);
    }
    /** Caller gets an independent immutable copy only after the directory is complete. */
    static Map<String,String> capture(FollowingDirectory directory){
        if(directory==null||!directory.complete()||directory.failed())return null;
        Map<String,String> out=new LinkedHashMap<>();
        for(FollowingDirectory.Account a:directory.search(""))out.put(a.id,a.name);
        return Collections.unmodifiableMap(out);
    }
    private static Record read(SharedPreferences p,String owner){
        Set<String> rows=p.getStringSet("history_"+owner,Collections.emptySet());
        if(rows==null||rows.size()>2*MAX+3)throw new IllegalStateException("Invalid history");
        if(rows.isEmpty())return empty(true);
        if(!rows.contains("v1"))throw new IllegalStateException("Unknown history version");
        Long previousTime=null,latestTime=null;
        Map<String,String> previous=new LinkedHashMap<>(),latest=new LinkedHashMap<>();
        for(String row:rows){
            if("v1".equals(row))continue;
            if(row.startsWith("p=")){
                if(previousTime!=null)throw new IllegalStateException("Duplicate time");
                previousTime=Long.valueOf(row.substring(2));continue;
            }
            if(row.startsWith("l=")){
                if(latestTime!=null)throw new IllegalStateException("Duplicate time");
                latestTime=Long.valueOf(row.substring(2));continue;
            }
            if(!row.startsWith("p|")&&!row.startsWith("l|"))throw new IllegalStateException("Invalid history row");
            String value=row.substring(2);
            String id=FeedMuteRules.ruleId(value),name=FeedMuteRules.ruleName(value);
            Map<String,String> map=row.startsWith("p|")?previous:latest;
            if(id==null||name==null||!value.equals(FeedMuteRules.rule(id,name))||map.put(id,name)!=null||map.size()>MAX)
                throw new IllegalStateException("Invalid history account");
        }
        if(previousTime==null||latestTime==null||previousTime<0||latestTime<=0||previousTime>=latestTime||
                (previousTime==0&&!previous.isEmpty()))throw new IllegalStateException("Invalid history timestamps");
        return new Record(true,previousTime,latestTime,previous,latest);
    }
    private static boolean write(SharedPreferences p,String owner,Record record){
        Set<String> rows=new LinkedHashSet<>();
        if(record.latestTime>0){
            rows.add("v1");rows.add("p="+record.previousTime);rows.add("l="+record.latestTime);
            for(Map.Entry<String,String> e:record.previous.entrySet())rows.add("p|"+FeedMuteRules.rule(e.getKey(),e.getValue()));
            for(Map.Entry<String,String> e:record.latest.entrySet())rows.add("l|"+FeedMuteRules.rule(e.getKey(),e.getValue()));
        }
        return p.edit().putStringSet("history_"+owner,rows).commit();
    }
    static synchronized Record snapshot(Context c,String owner){
        if(FeedMuteRules.id(owner)==null||uncertain.contains(owner))return empty(false);
        try{SharedPreferences p=prefs(c);return p==null?empty(false):read(p,owner);}
        catch(RuntimeException error){return empty(false);}
    }
    private static boolean valid(Map<String,String> data){
        if(data==null||data.size()>MAX)return false;
        for(Map.Entry<String,String> e:data.entrySet()){
            String name=e.getValue();
            if(FeedMuteRules.id(e.getKey())==null||name==null||!name.equals(FeedMuteRules.name(name)))return false;
        }
        return true;
    }
    static synchronized boolean save(Context c,String owner,Map<String,String> scan,long time){
        if(FeedMuteRules.id(owner)==null||time<=0||!valid(scan)||uncertain.contains(owner))return false;
        try{
            Map<String,String> copy=new LinkedHashMap<>(scan);if(!valid(copy))return false;
            SharedPreferences p=prefs(c);if(p==null)return false;
            Record before=read(p,owner);
            if(time==before.latestTime)return copy.equals(before.latest); // same scan cannot erase previous delta
            if(time<before.latestTime)return false;
            Record after=new Record(true,before.latestTime,time,before.latest,copy);
            return commit(p,owner,before,after);
        }catch(RuntimeException error){return false;}
    }
    static synchronized boolean clear(Context c,String owner){
        if(FeedMuteRules.id(owner)==null||uncertain.contains(owner))return false;
        try{
            SharedPreferences p=prefs(c);if(p==null)return false;
            Record before=read(p,owner);if(before.latestTime==0)return true;
            return commit(p,owner,before,empty(true));
        }catch(RuntimeException error){return false;}
    }
    private static boolean commit(SharedPreferences p,String owner,Record before,Record after){
        try{if(write(p,owner,after))return true;}catch(RuntimeException ignored){}
        uncertain.add(owner);
        try{if(write(p,owner,before))uncertain.remove(owner);}catch(RuntimeException ignored){}
        return false;
    }
}
