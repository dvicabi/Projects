package com.feurstagram.extension;

import java.util.*;

/** A complete directory means the native continuation has ended, never just a loaded page. */
final class FollowingDirectory {
    static final int MAX_ACCOUNTS = 10000, MAX_PAGES = 1000, MAX_PAGE_ACCOUNTS = 500;
    static final int MAX_NO_PROGRESS_PAGES = 5;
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
    private int pages,noProgress;
    private boolean complete,failed,requiresRestart;
    private String problem;
    void reset(){accounts.clear();cursors.clear();cursor=null;pages=0;noProgress=0;complete=false;failed=false;requiresRestart=false;problem=null;}
    String cursor(){return cursor;}
    int size(){return accounts.size();}
    boolean complete(){return complete;}
    boolean failed(){return failed;}
    String problem(){return problem;}
    boolean restartRequired(){return requiresRestart;}
    void fail(String reason){failed=true;problem=reason;requiresRestart|="account_limit".equals(reason)||"page_limit".equals(reason);}
    void retry(){if(!complete&&!restartRequired()){failed=false;problem=null;noProgress=0;}}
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
    boolean append(String requested,List<Account> page,String next,Boolean hasMore){
        if(complete||failed||!Objects.equals(cursor,requested))return false;
        if(page==null||page.size()>MAX_PAGE_ACCOUNTS){fail("invalid_page");return false;}
        if(!FollowingPageNative.paginationValid(hasMore,next)){fail("invalid_pagination");return false;}
        if(next!=null&&next.isEmpty())next=null;
        if(next!=null&&(next.equals(requested)||cursors.contains(next))){fail("cursor_loop");return false;}
        if(pages>=MAX_PAGES){fail("page_limit");return false;}
        // Validate a bounded page delta before touching committed rows.
        // Avoid copying the entire accumulated directory on each continuation.
        Map<String,Account> delta=new LinkedHashMap<>();
        int added=0;
        for(Account a:page){
            if(a==null){fail("invalid_account");return false;}
            if(!accounts.containsKey(a.id)&&!delta.containsKey(a.id))added++;
            delta.put(a.id,a);
            if(accounts.size()+added>MAX_ACCOUNTS){fail("account_limit");return false;}
        }
        int stalled=added==0&&Boolean.TRUE.equals(hasMore)?noProgress+1:0;
        if(stalled>=MAX_NO_PROGRESS_PAGES){fail("no_progress");return false;}
        accounts.putAll(delta);pages++;
        noProgress=stalled;
        cursor=next;
        if(Boolean.FALSE.equals(hasMore))complete=true;
        else cursors.add(next);
        // Keep the last valid page and its continuation, but never fetch past a
        // hard local bound or describe that bound as the end of the service list.
        if(!complete&&pages>=MAX_PAGES)fail("page_limit");
        else if(!complete&&accounts.size()>=MAX_ACCOUNTS)fail("account_limit");
        return true;
    }
}
