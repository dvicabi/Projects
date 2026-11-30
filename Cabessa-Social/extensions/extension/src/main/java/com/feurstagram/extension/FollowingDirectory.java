package com.feurstagram.extension;

import java.util.*;

/** A complete directory means the native continuation has ended, never just a loaded page. */
final class FollowingDirectory {
    static final int MAX_ACCOUNTS = 10000, MAX_PAGES = 1000;
    static final class Account {
        final String id,name;
        Account(String id,String name) {
            this.id=FeedMuteRules.id(id); this.name=FeedMuteRules.name(name);
            if(this.id==null || this.name==null) throw new IllegalArgumentException("Invalid following account");
        }
    }
    private final Map<String,Account> accounts = new LinkedHashMap<>();
    private final Set<String> cursors = new HashSet<>();
    private String cursor;
    private int pages;
    private boolean complete,failed;
    private String problem;
    void reset(){accounts.clear();cursors.clear();cursor=null;pages=0;complete=false;failed=false;problem=null;}
    String cursor(){return cursor;}
    int size(){return accounts.size();}
    boolean complete(){return complete;}
    boolean failed(){return failed;}
    String problem(){return problem;}
    void fail(String reason){failed=true;problem=reason;}
    void retry(){if(!complete){failed=false;problem=null;}}
    boolean contains(String id){return accounts.containsKey(id);}
    Account find(String id){return accounts.get(id);}
    List<Account> search(String query){
        String q=query==null?"":query.trim().toLowerCase(Locale.ROOT);
        if(q.startsWith("@"))q=q.substring(1);
        List<Account> result=new ArrayList<>();
        for(Account a:accounts.values())if(a.name.contains(q))result.add(a);
        result.sort(Comparator.comparing((Account a)->a.name).thenComparing(a->a.id));
        return result;
    }
    boolean append(String requested,List<Account> page,String next){
        if(complete||failed||!Objects.equals(cursor,requested))return false;
        if(page==null){fail("invalid_page");return false;}
        // Validate every item before committing the page.
        Map<String,Account> merged=new LinkedHashMap<>(accounts);
        for(Account a:page){
            if(a==null){fail("invalid_account");return false;}
            merged.put(a.id,a);
            if(merged.size()>MAX_ACCOUNTS){fail("account_limit");return false;}
        }
        if(next!=null && next.isEmpty())next=null;
        if(next!=null && (next.length()>4096 || next.equals(requested) || cursors.contains(next))){fail("cursor_loop");return false;}
        if(pages>=MAX_PAGES){fail("page_limit");return false;}
        accounts.clear();accounts.putAll(merged);pages++;
        cursor=next;
        if(next==null)complete=true;
        else cursors.add(next);
        return true;
    }
}
