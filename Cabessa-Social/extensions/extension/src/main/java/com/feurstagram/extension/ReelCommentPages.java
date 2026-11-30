package com.feurstagram.extension;

import java.util.*;

/** Explicit pagination of comments for one Reel, never media recommendations. */
final class ReelCommentPages {
    static final int MAX_COMMENTS=1000,MAX_PAGES=50;
    static final class Item {
        final String id,author,text;
        Item(String id,String author,String text){
            this.id=FeedMuteRules.id(id);this.author=FeedMuteRules.name(author);
            this.text=text==null?null:text.length()>4000?text.substring(0,4000):text;
        }
        boolean valid(){return id!=null&&author!=null&&text!=null&&!text.trim().isEmpty();}
    }
    private final LinkedHashMap<String,Item> items=new LinkedHashMap<>();
    private final Set<String> cursors=new HashSet<>();
    private String next;
    private boolean loaded,complete,limited;
    private int pages;
    String cursor(){return next;}
    boolean loaded(){return loaded;}
    boolean complete(){return complete;}
    boolean limited(){return limited;}
    List<Item> items(){return new ArrayList<>(items.values());}
    void clear(){items.clear();cursors.clear();next=null;loaded=false;complete=false;limited=false;pages=0;}
    boolean addConfirmed(Item item){
        if(item==null||!item.valid()||(items.size()>=MAX_COMMENTS&&!items.containsKey(item.id)))return false;
        LinkedHashMap<String,Item> nextItems=new LinkedHashMap<>();nextItems.put(item.id,item);nextItems.putAll(items);
        items.clear();items.putAll(nextItems);return true;
    }
    boolean append(String requested,List<Item> page,String cursor){
        if(complete||limited||!Objects.equals(requested,next)||page==null||page.size()>500)return false;
        if(cursor!=null&&cursor.isEmpty())cursor=null;
        if(cursor!=null&&(cursor.length()>4096||cursor.equals(requested)||cursors.contains(cursor)))return false;
        LinkedHashMap<String,Item> merged=new LinkedHashMap<>(items);
        for(Item item:page){
            if(item==null||!item.valid())continue; // unsupported non-text entries not invented
            if(merged.size()>=MAX_COMMENTS&&!merged.containsKey(item.id)){limited=true;break;}
            merged.putIfAbsent(item.id,item);
        }
        items.clear();items.putAll(merged);loaded=true;pages++;
        next=cursor;
        if(cursor==null&&!limited)complete=true;
        else if(cursor!=null)cursors.add(cursor);
        if(pages>=MAX_PAGES&&!complete)limited=true;
        return true;
    }
}
