package com.feurstagram.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.text.DateFormat;
import java.util.Date;

/** Account-local comparison with individually confirmed native unfollow actions. */
final class FollowerManagement {
    private static final int PAGE_SIZE = 30;
    private FollowerManagement() {}

    static void show(Activity activity) {
        if (!Activities.hasWindow(activity)) return;
        try { new Screen(activity).show(); }
        catch (RuntimeException | LinkageError error) {
            Toast.makeText(activity, Settings.label(activity, "Could not open follower management.",
                    "לא ניתן לפתוח את ניהול העוקבים."), Toast.LENGTH_SHORT).show();
        }
    }

    private static final class Screen {
        final Activity activity;
        final Settings.Page page;
        final Dialog dialog;
        final FollowingAccountLoader following, followers;
        final RelationshipStatusCheck individual;
        final RelationshipUnfollow unfollow;
        final Set<String> noLongerFollowing=new HashSet<>();
        String actionMessage="";
        RelationshipStatusEvidence.Result individualResult;
        String checkedId,checkedName;
        long checkedAt;
        boolean checkedUnknown;
        final TextView state, summary, verification, results;
        final EditText search;
        final Button scan, mode, previous, next, protectedFilter, protectedList;
        final Button historyOpen,historySave,historyFilter,historyClear,verifiedProfile,toolsToggle;
        final LinearLayout toolsPanel;
        boolean toolsExpanded;
        AlertDialog pendingConfirmation;
        final Handler historyMain=new Handler(Looper.getMainLooper());
        final Runnable expireIndividual=this::render;
        RelationshipComparison.Index comparison;
        RelationshipHistory.Record history;
        boolean historyMode,historyGained=true,historyBusy;
        long historyGeneration,completedWallTime,lastSavedScan;
        final LinearLayout rows;
        RelationshipComparison.Mode selected = RelationshipComparison.Mode.NOT_FOLLOWING_BACK;
        int stage, offset;
        long completedAt;
        String targetId, targetName;
        boolean closed, showProtected;

        Screen(Activity activity) {
            this.activity = activity;
            page = Settings.newPage(activity);
            Settings.addPageTitle(page, tr("Manage followers", "ניהול עוקבים"),
                    tr("Review and verify each account before unfollowing.",
                            "בדוק כל משתמש לפני הסרת מעקב."));
            dialog = Settings.newPageDialog(activity, page.root);
            state = body();
            state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            summary = body();
            verification = body();
            verifiedProfile=CabessaUi.secondaryButton(activity,tr("Open verified profile","פתח פרופיל שאומת להסרת מעקב"));
            page.content.addView(verifiedProfile);
            verifiedProfile.setOnClickListener(v->openVerifiedProfile());
            scan = CabessaUi.primaryButton(activity, tr("Scan lists", "בדוק רשימות"));
            page.content.addView(scan);
            scan.setOnClickListener(v -> {
                if (stage != 0) stop();
                else begin(null, null);
            });
            search = new EditText(activity);
            search.setSingleLine(true);
            search.setHint(tr("Search username", "חיפוש שם משתמש"));
            search.setTextDirection(View.TEXT_DIRECTION_LTR);
            search.setTextColor(CabessaUi.colors(activity).text);
            search.setHintTextColor(CabessaUi.colors(activity).secondary);
            search.setSaveEnabled(false);
            search.setMinimumHeight(Settings.dp(activity, 48));
            page.content.addView(search);
            mode = CabessaUi.secondaryButton(activity, modeLabel(selected));
            page.content.addView(mode);
            mode.setOnClickListener(v -> chooseMode());
            toolsToggle=CabessaUi.textButton(activity,tr("More tools","כלים נוספים"));
            page.content.addView(toolsToggle);
            toolsToggle.setOnClickListener(v->{toolsExpanded=!toolsExpanded;render();});
            toolsPanel=new LinearLayout(activity);
            toolsPanel.setOrientation(LinearLayout.VERTICAL);
            page.content.addView(toolsPanel);
            protectedFilter=CabessaUi.secondaryButton(activity,tr("Show protected","הצג מוחרגים"));
            toolsPanel.addView(protectedFilter);
            protectedFilter.setOnClickListener(v->{showProtected=!showProtected;offset=0;render();});
            protectedList=CabessaUi.secondaryButton(activity,tr("Always keep following","אנשים שארצה להמשיך לעקוב אחריהם"));
            toolsPanel.addView(protectedList);
            protectedList.setOnClickListener(v->manageProtected());
            historyOpen=CabessaUi.secondaryButton(activity,tr("Follower history","היסטוריית עוקבים"));
            toolsPanel.addView(historyOpen);
            historyOpen.setOnClickListener(v->toggleHistory());
            historySave=CabessaUi.secondaryButton(activity,tr("Save scan and compare history","שמור בדיקה והשווה להיסטוריה"));
            toolsPanel.addView(historySave);
            historySave.setOnClickListener(v->confirmHistorySave());
            historyFilter=CabessaUi.secondaryButton(activity,tr("New followers","עוקבים חדשים"));
            toolsPanel.addView(historyFilter);
            historyFilter.setOnClickListener(v->{historyGained=!historyGained;offset=0;render();});
            historyClear=CabessaUi.secondaryButton(activity,tr("Clear saved history","מחק היסטוריה מקומית"));
            toolsPanel.addView(historyClear);
            historyClear.setOnClickListener(v->{
                if(!current()||historyBusy||!historyMode)return;
                new AlertDialog.Builder(activity)
                    .setMessage(tr("Clear the saved follower snapshots on this phone? No Instagram account is changed.",
                        "למחוק את רשימות העוקבים שנשמרו בטלפון? אין שינוי בחשבון האינסטגרם."))
                    .setPositiveButton(android.R.string.ok,(d,w)->historyOperation(2))
                    .setNegativeButton(android.R.string.cancel,null).show();
            });
            results = body();
            rows = new LinearLayout(activity);
            rows.setOrientation(LinearLayout.VERTICAL);
            page.content.addView(rows);
            LinearLayout navigation = new LinearLayout(activity);
            previous = CabessaUi.secondaryButton(activity, tr("Previous", "הקודם"));
            next = CabessaUi.secondaryButton(activity, tr("Next", "הבא"));
            navigation.addView(previous, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            navigation.addView(next, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            page.content.addView(navigation);
            previous.setOnClickListener(v -> { offset = Math.max(0, offset-PAGE_SIZE); render(); page.scroll.scrollTo(0,0); });
            next.setOnClickListener(v -> { offset += PAGE_SIZE; render(); page.scroll.scrollTo(0,0); });
            page.addAction(CabessaUi.secondaryButton(activity, tr("Done", "סיום"))).setOnClickListener(v -> dialog.dismiss());
            following = new FollowingAccountLoader(activity, this::changed);
            followers = new FollowingAccountLoader(activity, this::changed, true);
            individual=new RelationshipStatusCheck(activity,following.owner);
            unfollow=new RelationshipUnfollow(activity,following.owner);
            dialog.setOnDismissListener(d -> {
                closed = true; stage = 0; dismissConfirmation();
                individual.close();unfollow.close();following.close();followers.close();
                noLongerFollowing.clear();actionMessage="";
                clearHistoryView();historyMain.removeCallbacksAndMessages(null);
                comparison=null;following.directory.reset(); followers.directory.reset();
            });
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
                public void onTextChanged(CharSequence s,int start,int before,int count) { offset=0; render(); }
                public void afterTextChanged(Editable e) {}
            });
        }

        TextView body() {
            TextView view = new TextView(activity);
            Settings.body(view);
            view.setPadding(0, Settings.dp(activity,6),0,Settings.dp(activity,6));
            page.content.addView(view);
            return view;
        }
        String tr(String en,String he) { return Settings.label(activity,en,he); }
        String modeLabel(RelationshipComparison.Mode value) {
            switch(value) {
                case MUTUAL: return tr("Mutual following","מעקב הדדי");
                case NOT_FOLLOWED_BACK: return tr("You don't follow back","אתה לא עוקב בחזרה");
                default: return tr("Don't follow you back","לא עוקבים אחריך בחזרה");
            }
        }
        void show() { render(); dialog.show(); }
        boolean current() {
            return !closed && following.current() && followers.current()
                    && following.owner != null && following.owner.equals(followers.owner);
        }
        void chooseMode() {
            RelationshipComparison.Mode[] modes = RelationshipComparison.Mode.values();
            String[] labels = new String[modes.length];
            for(int i=0;i<modes.length;i++) labels[i]=modeLabel(modes[i]);
            new AlertDialog.Builder(activity).setTitle(tr("Show","הצג"))
                    .setSingleChoiceItems(labels, selected.ordinal(), (d, which) -> {
                        selected=modes[which]; offset=0; mode.setText(modeLabel(selected));
                        d.dismiss(); render();
                    }).setNegativeButton(android.R.string.cancel,null).show();
        }
        void begin(String id,String name) {
            if(!current() || stage!=0 || unfollow.running()) return;
            individual.cancel();clearIndividual();noLongerFollowing.clear();actionMessage="";
            comparison=null;completedWallTime=0;lastSavedScan=0;
            completedAt=0; targetId=id; targetName=name; offset=0;
            following.directory.reset(); followers.directory.reset();
            stage=1; following.start(); render();
        }
        void stop() {
            stage=0; completedAt=0;completedWallTime=0;comparison=null; following.stop(); followers.stop(); render();
        }
        void changed() {
            if(closed) return;
            if(!current()) {
                // Leaving the account screen invalidates even a completed snapshot.
                // Clear directories before callbacks so old owner data is not rendered.
                boolean active=stage!=0;
                dismissConfirmation();individual.cancel();unfollow.cancel();clearIndividual();clearHistoryView();
                noLongerFollowing.clear();actionMessage="";
                comparison=null;completedWallTime=0;lastSavedScan=0;
                stage=0; completedAt=0; targetId=null; targetName=null; offset=0;
                following.directory.reset(); followers.directory.reset();
                if(active){following.stop(); followers.stop();}
            } else if(stage==1 && !following.running()) {
                if(following.directory.complete() && !following.directory.failed()) {
                    stage=2; followers.start();
                } else stage=0;
            } else if(stage==2 && !followers.running()) {
                stage=0;
                comparison=RelationshipComparison.index(following.directory,followers.directory);
                if(comparison!=null){
                    completedAt=SystemClock.elapsedRealtime();
                    completedWallTime=System.currentTimeMillis();
                }
            }
            render();
        }
        boolean ready() {
            return current() && stage==0 && completedAt>0 && comparison!=null
                    && RelationshipComparison.ready(following.directory,followers.directory);
        }
        boolean recent() { return ready() && SystemClock.elapsedRealtime()-completedAt<=300000; }
        void clearIndividual(){
            historyMain.removeCallbacks(expireIndividual);
            individualResult=null;checkedId=null;checkedName=null;checkedAt=0;checkedUnknown=false;
        }
        boolean individualRecent(String id){
            return ready()&&id!=null&&id.equals(checkedId)&&individualResult!=null&&checkedAt>0
                    &&SystemClock.elapsedRealtime()-checkedAt<=120000;
        }
        String individualLabel(){
            if(individual.running())return tr("Checking @","בודק את @")+checkedName+"…";
            if(checkedUnknown)return "@"+checkedName+" — "+tr("Could not verify directly. No status inferred.",
                    "לא ניתן לאמת ישירות. אין להסיק מצב מעקב.");
            if(individualResult==null)return "";
            return "@"+checkedName+" — "+tr("Direct check: ","בדיקה פרטנית: ")+
                    (individualResult.followedBy?tr("follows you","עוקב אחריך"):tr("does not follow you","לא עוקב אחריך"))+
                    " · "+(individualResult.following?tr("you follow","אתה עוקב"):tr("you do not follow","אתה לא עוקב"))+
                    (individualRecent(checkedId)?"":tr(" (outdated)"," (לא עדכני)"));
        }
        void checkAccount(FollowingDirectory.Account account){
            if(!ready()||individual.running()||unfollow.running())return;
            actionMessage="";clearIndividual();checkedId=account.id;checkedName=account.name;
            boolean started=individual.start(account.id,result->{
                if(!ready()||!account.id.equals(checkedId)){clearIndividual();render();return;}
                individualResult=result;checkedUnknown=result==null;
                checkedAt=result==null?0:SystemClock.elapsedRealtime();
                if(result!=null)historyMain.postDelayed(expireIndividual,120001);
                render();
            });
            if(!started)checkedUnknown=true;
            render();
        }
        boolean canUnfollow(FollowingDirectory.Account account){
            if(account==null||!individualRecent(account.id)||unfollow.running()||individual.running()||
                    noLongerFollowing.contains(account.id)||!individualResult.following||individualResult.followedBy)return false;
            RelationshipExclusions.Snapshot kept=RelationshipExclusions.snapshot(activity,following.owner);
            return kept.valid&&!kept.contains(account.id);
        }
        void dismissConfirmation(){
            AlertDialog old=pendingConfirmation;
            pendingConfirmation=null;
            if(old!=null)old.dismiss();
        }
        void confirmUnfollow(FollowingDirectory.Account account){
            if(pendingConfirmation!=null||!canUnfollow(account))return;
            final long scanStamp=completedAt;
            AlertDialog confirmation=new AlertDialog.Builder(activity)
                .setTitle(tr("Unfollow @","הסר מעקב מ־@")+account.name+"?")
                .setMessage(tr("Instagram will be checked again before a single unfollow. If the account follows you back or cannot be verified, no removal will be sent. The result will be checked again.",
                    "אינסטגרם תיבדק שוב לפני הסרה אחת. אם המשתמש עוקב אחריך בחזרה או שלא ניתן לאמת אותו, לא תישלח הסרה. לאחר מכן תתבצע בדיקה חוזרת."))
                .setPositiveButton(tr("Unfollow","הסר מעקב"),(d,w)->{
                    if(completedAt!=scanStamp||!canUnfollow(account))return;
                    performUnfollow(account);
                }).setNegativeButton(android.R.string.cancel,null).create();
            pendingConfirmation=confirmation;
            confirmation.setOnDismissListener(d->{if(pendingConfirmation==confirmation)pendingConfirmation=null;});
            confirmation.show();
        }
        void performUnfollow(FollowingDirectory.Account account){
            if(!canUnfollow(account))return;
            clearIndividual();
            actionMessage=tr("Checking and removing @","בודק ומסיר מעקב מ־@")+account.name+"…";
            boolean started=unfollow.startConfirmed(account.id,outcome->{
                if(!ready())return;
                String message;
                switch(outcome){
                    case REMOVED:
                        noLongerFollowing.add(account.id);
                        message=tr("Unfollowed and verified","המעקב הוסר ואומת");break;
                    case NOT_FOLLOWING:
                        noLongerFollowing.add(account.id);
                        message=tr("Verified: you do not follow this account","אומת שאינך עוקב אחריו כעת");break;
                    case NOW_MUTUAL:
                        message=tr("Now follows you; do not remove from this review","המשתמש עוקב אחריך כעת; לא להסיר מרשימה זו");break;
                    case STILL_FOLLOWING:
                        message=tr("Still following on readback. No automatic retry.","עדיין עוקב לפי הבדיקה החוזרת. אין ניסיון נוסף אוטומטי.");break;
                    case PROTECTED:
                        message=tr("Protected or unavailable; no removal sent","מוחרג או לא זמין; לא נשלחה הסרה");break;
                    case NOT_VERIFIED:
                        message=tr("Could not verify; no removal sent","לא ניתן לאמת; לא נשלחה הסרה");break;
                    default:
                        message=tr("Outcome unknown. Verify again before another action.","תוצאת הפעולה אינה ידועה. אמת שוב לפני פעולה נוספת.");
                }
                actionMessage="@"+account.name+" — "+message;
                render();
            });
            if(!started)actionMessage=tr("Action unavailable. Verify again.","הפעולה אינה זמינה. אמת שוב.");
            render();
        }
        void openVerifiedProfile(){
            if(unfollow.running()||!individualRecent(checkedId)||!individualResult.following||individualResult.followedBy){render();return;}
            RelationshipExclusions.Snapshot kept=RelationshipExclusions.snapshot(activity,following.owner);
            if(!kept.valid||kept.contains(checkedId)){render();return;}
            FollowingDirectory.Account account=following.directory.find(checkedId);
            if(account!=null)openProfile(account,true);
        }
        void toggleHistory(){
            if(historyBusy||!current()||stage!=0||individual.running()||unfollow.running())return;
            historyMode=!historyMode;offset=0;history=null;
            if(historyMode){toolsExpanded=true;historyOperation(0);}else render();
        }
        void confirmHistorySave(){
            if(!ready()||individual.running()||unfollow.running()||historyBusy||lastSavedScan==completedAt)return;
            new AlertDialog.Builder(activity)
                .setTitle(tr("Save on this phone?","לשמור בטלפון?"))
                .setMessage(tr("Only the last two explicitly saved complete follower lists are stored for this account.",
                    "רק שתי רשימות העוקבים המלאות האחרונות שבחרת לשמור יישמרו עבור חשבון זה."))
                .setPositiveButton(android.R.string.ok,(d,w)->historyOperation(1))
                .setNegativeButton(android.R.string.cancel,null).show();
        }
        void clearHistoryView(){
            historyGeneration++;historyMode=false;historyBusy=false;history=null;
        }
        // operation 0=read, 1=save completed scan, 2=clear. Disk I/O never blocks the UI.
        void historyOperation(int operation){
            if(closed||historyBusy||!current()||stage!=0||individual.running()||unfollow.running())return;
            if(operation==1&&(!ready()||lastSavedScan==completedAt))return;
            if(operation==2&&!historyMode)return;
            Map<String,String> scanData=operation==1?RelationshipHistory.capture(followers.directory):null;
            if(operation==1&&scanData==null)return;
            final long generation=++historyGeneration,scanStamp=completedAt,wallTime=completedWallTime;
            final String owner=following.owner;
            final Context context=activity.getApplicationContext();
            historyMode=true;toolsExpanded=true;historyBusy=true;history=null;offset=0;render();
            RelationshipHistory.IO.execute(()->{
                boolean ok=operation==0||(operation==1?RelationshipHistory.save(context,owner,scanData,wallTime):
                        RelationshipHistory.clear(context,owner));
                RelationshipHistory.Record record=RelationshipHistory.snapshot(context,owner);
                historyMain.post(()->{
                    if(closed||generation!=historyGeneration)return;
                    historyBusy=false;
                    if(!current()||!owner.equals(following.owner)){clearHistoryView();render();return;}
                    history=record;
                    if(operation==1&&ok)lastSavedScan=scanStamp;
                    if(operation==2&&ok)lastSavedScan=0;
                    if(operation!=0)Toast.makeText(activity,ok?tr("Saved locally","הפעולה נשמרה בטלפון"):
                        tr("Could not confirm the history change","לא ניתן לאשר את השינוי בהיסטוריה"),Toast.LENGTH_SHORT).show();
                    render();
                });
            });
        }
        void renderHistory(boolean active){
            rows.removeAllViews();verification.setText("");verification.setVisibility(View.GONE);summary.setText("");results.setText("");results.setVisibility(View.VISIBLE);
            previous.setEnabled(false);next.setEnabled(false);
            historyFilter.setEnabled(active&&!historyBusy&&history!=null&&history.valid&&history.previousTime>0);
            historyFilter.setText(historyGained?tr("New followers · show missing","עוקבים חדשים · הצג חסרים"):
                    tr("Missing followers · show new","עוקבים חסרים · הצג חדשים"));
            historyClear.setEnabled(active&&!historyBusy&&history!=null&&history.valid&&history.latestTime>0);
            if(!active){state.setText(tr("Account unavailable","החשבון אינו זמין"));return;}
            if(historyBusy){state.setText(tr("Reading local history…","טוען היסטוריה מקומית…"));return;}
            if(history==null||!history.valid){
                state.setText(tr("Saved history unavailable. It was not overwritten.","ההיסטוריה אינה זמינה. היא לא נדרסה."));return;
            }
            if(history.latestTime==0){
                state.setText(tr("No saved scans. Save a completed scan to start.","אין בדיקות שמורות. שמור בדיקה מלאה כדי להתחיל."));return;
            }
            DateFormat format=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT);
            summary.setText(tr("Last saved: ","בדיקה אחרונה: ")+format.format(new Date(history.latestTime)));
            if(history.previousTime==0){
                state.setText(tr("First saved scan. Save another complete scan to see changes.",
                        "בדיקה ראשונה נשמרה. שמור בדיקה מלאה נוספת כדי לראות שינויים."));return;
            }
            state.setText(tr("Compared with: ","בהשוואה לבדיקה מ: ")+format.format(new Date(history.previousTime)));
            verification.setText(tr("New: ","חדשים: ")+history.gained.size()+" · "+tr("Missing: ","חסרים: ")+history.missing.size());
            verification.setVisibility(View.VISIBLE);
            List<RelationshipHistory.Change> list=history.search(historyGained,search.getText().toString());
            if(offset>=list.size())offset=Math.max(0,((list.size()-1)/PAGE_SIZE)*PAGE_SIZE);
            int end=Math.min(list.size(),offset+PAGE_SIZE);
            results.setText(tr("Matches: ","תוצאות: ")+list.size());
            String note=historyGained?tr("New in last saved list","נוסף לרשימה האחרונה"):
                    tr("Not in last saved list; reason unknown","לא מופיע ברשימה האחרונה; הסיבה אינה ידועה");
            for(int i=offset;i<end;i++)Settings.makeRow(activity,rows,"@"+list.get(i).name,note);
            Settings.sealGroup(activity,rows);previous.setEnabled(offset>0);next.setEnabled(end<list.size());
        }
        void render() {
            if(closed) return;
            boolean active=current(), ready=ready();
            toolsToggle.setVisibility(historyMode?View.GONE:View.VISIBLE);
            toolsToggle.setText(toolsExpanded?tr("Hide tools","הסתר כלים"):tr("More tools","כלים נוספים"));
            toolsToggle.setEnabled(!unfollow.running());
            toolsPanel.setVisibility(historyMode||toolsExpanded?View.VISIBLE:View.GONE);
            historyOpen.setEnabled(active&&stage==0&&!individual.running()&&!unfollow.running()&&!historyBusy);
            historyOpen.setText(historyMode?tr("Back to scan results","חזור לתוצאות הבדיקה"):tr("Follower history","היסטוריית עוקבים"));
            historySave.setVisibility(historyMode?View.GONE:View.VISIBLE);
            historySave.setEnabled(ready&&!historyBusy&&!individual.running()&&!unfollow.running()&&lastSavedScan!=completedAt);
            historyFilter.setVisibility(historyMode?View.VISIBLE:View.GONE);
            historyClear.setVisibility(historyMode?View.VISIBLE:View.GONE);
            scan.setVisibility(historyMode?View.GONE:View.VISIBLE);
            mode.setVisibility(historyMode?View.GONE:View.VISIBLE);
            protectedList.setVisibility(historyMode?View.GONE:View.VISIBLE);
            if(historyMode){
                protectedFilter.setVisibility(View.GONE);verifiedProfile.setVisibility(View.GONE);
                renderHistory(active);return;
            }
            RelationshipExclusions.Snapshot kept=active?RelationshipExclusions.snapshot(activity,following.owner):null;
            boolean exclusionsValid=kept!=null&&kept.valid;
            boolean verified=individualRecent(checkedId)&&individualResult.following&&!individualResult.followedBy
                    &&exclusionsValid&&!kept.contains(checkedId);
            verifiedProfile.setVisibility(verified&&toolsExpanded?View.VISIBLE:View.GONE);
            verifiedProfile.setEnabled(verified&&!individual.running()&&!unfollow.running());
            protectedList.setEnabled(exclusionsValid&&stage==0&&!individual.running()&&!unfollow.running());
            protectedList.setText(tr("Always keep following","אנשים שארצה להמשיך לעקוב אחריהם")+
                    (exclusionsValid?" ("+kept.entries.size()+")":""));
            protectedFilter.setVisibility(selected==RelationshipComparison.Mode.NOT_FOLLOWING_BACK?View.VISIBLE:View.GONE);
            protectedFilter.setEnabled(ready&&exclusionsValid);
            protectedFilter.setText(showProtected?tr("Hide protected","הסתר מוחרגים"):tr("Show protected","הצג מוחרגים"));
            scan.setEnabled(active&&!unfollow.running());
            scan.setText(stage!=0?tr("Stop scan","עצור בדיקה"):tr("Refresh both lists","רענן את שתי הרשימות"));
            summary.setText(active ? tr("Following: ","נעקבים: ")+following.directory.size()
                    +"   "+tr("Followers: ","עוקבים: ")+followers.directory.size() : "");
            String message;
            if(!active) message=tr("Account unavailable. Reopen from your own profile.","החשבון אינו זמין. פתח מחדש מהפרופיל שלך.");
            else if(stage==1) message=tr("Loading following list…","טוען נעקבים…");
            else if(stage==2) message=tr("Loading followers list…","טוען עוקבים…");
            else if(ready) message=tr("Both lists completed. Snapshot, not continuous live status.","שתי הרשימות נטענו עד הסוף. זו תוצאת בדיקה, לא מצב חי מתמשך.");
            else if(following.directory.failed()||followers.directory.failed())
                message=tr("Scan failed or hit a limit. No negative matches are shown. Refresh to try again.",
                        "הבדיקה נכשלה או הגיעה למגבלה. לא מוצגים אנשים כמי שאינם עוקבים. אפשר לרענן ולנסות שוב.");
            else message=tr("Start a scan to compare complete lists.","התחל בדיקה כדי להשוות רשימות מלאות.");
            if(active&&!exclusionsValid)message+="\n"+tr("Saved exclusions unavailable. Review actions disabled.",
                    "לא ניתן לקרוא את רשימת ההחרגות. פעולות הבדיקה מושבתות.");
            state.setText(message);
            String verificationText=actionMessage.isEmpty()?individualLabel():actionMessage;
            verification.setText(verificationText);
            verification.setVisibility(verificationText.isEmpty()?View.GONE:View.VISIBLE);
            rows.removeAllViews();
            previous.setEnabled(false); next.setEnabled(false);
            if(!ready) { results.setText("");results.setVisibility(View.GONE); return; }
            results.setVisibility(View.VISIBLE);
            int nonreciprocal=comparison.count(RelationshipComparison.Mode.NOT_FOLLOWING_BACK);
            int fans=comparison.count(RelationshipComparison.Mode.NOT_FOLLOWED_BACK);
            int mutual=comparison.count(RelationshipComparison.Mode.MUTUAL);
            summary.setText(tr("Scan: ","סריקה: ")+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT)
                    .format(new Date(completedWallTime))+"\n"+tr("Following: ","נעקבים: ")+following.directory.size()
                    +"   "+tr("Followers: ","עוקבים: ")+followers.directory.size()
                    +"\n"+tr("Not following back: ","לא עוקבים בחזרה: ")+nonreciprocal
                    +"   "+tr("Mutual: ","הדדי: ")+mutual
                    +"\n"+tr("You don't follow back: ","אתה לא עוקב בחזרה: ")+fans
                    +(noLongerFollowing.isEmpty()?"":"\n"+tr("No longer followed, verified after scan: ","כבר לא במעקב, אומת לאחר הסריקה: ")+noLongerFollowing.size()));
            if(targetId!=null) {
                RelationshipComparison.Mode found=RelationshipComparison.relationship(following.directory,followers.directory,targetId);
                FollowingDirectory.Account now=following.directory.find(targetId);
                if(now==null) now=followers.directory.find(targetId);
                if(checkedId==null&&actionMessage.isEmpty()){
                    verification.setText(tr("Recheck: ","בדיקה חוזרת: ")+"@"+(now==null?targetName:now.name)+" — "+
                        (found==null?tr("Not present in either completed list","לא נמצא באף אחת מהרשימות המלאות"):modeLabel(found)));
                    verification.setVisibility(View.VISIBLE);
                }
            }
            List<FollowingDirectory.Account> matches=new ArrayList<>(comparison.search(selected,search.getText().toString()));
            if(selected!=RelationshipComparison.Mode.NOT_FOLLOWED_BACK)
                matches.removeIf(account->noLongerFollowing.contains(account.id));
            if(exclusionsValid&&!showProtected&&selected==RelationshipComparison.Mode.NOT_FOLLOWING_BACK)
                matches.removeIf(account->kept.contains(account.id));
            if(offset>=matches.size()) offset=Math.max(0, ((matches.size()-1)/PAGE_SIZE)*PAGE_SIZE);
            int end=Math.min(matches.size(),offset+PAGE_SIZE);
            results.setText(matches.isEmpty()?tr("No matches","אין תוצאות"):tr("Matches: ","תוצאות: ")+matches.size()+" ("+(offset+1)+"–"+end+")");
            for(int i=offset;i<end;i++){
                FollowingDirectory.Account account=matches.get(i);
                boolean isProtected=exclusionsValid&&kept.contains(account.id);
                String note=tr("Scan: ","לפי הסריקה: ")+modeLabel(selected)+(isProtected?" · "+tr("Protected","מוחרג מרשימת הבדיקה"):"");
                if(individualRecent(account.id))note+="\n"+individualLabel();
                else if(account.id.equals(checkedId)&&checkedUnknown)note+="\n"+tr("Direct check unavailable","לא ניתן לאמת ישירות");
                LinearLayout row=Settings.makeRow(activity,rows,"@"+account.name,note);
                boolean removable=canUnfollow(account);
                boolean review=selected==RelationshipComparison.Mode.NOT_FOLLOWING_BACK&&!isProtected;
                Button action=CabessaUi.textButton(activity,removable?tr("Unfollow","הסר מעקב"):
                        review?tr("Verify","אמת"):tr("Options","אפשרויות"));
                action.setMinimumWidth(Settings.dp(activity,64));
                action.setContentDescription(action.getText()+" @"+account.name);
                row.addView(action);action.setEnabled(exclusionsValid&&!individual.running()&&!unfollow.running());
                action.setOnClickListener(v -> {
                    if(unfollow.running())return;
                    if(canUnfollow(account))confirmUnfollow(account);
                    else if(review)checkAccount(account);
                    else actions(account);
                });
                if(exclusionsValid)row.setOnClickListener(v -> actions(account));
            }
            Settings.sealGroup(activity,rows);
            previous.setEnabled(offset>0); next.setEnabled(end<matches.size());
        }
        void actions(FollowingDirectory.Account account) {
            if(!ready()||individual.running()||unfollow.running())return;
            RelationshipExclusions.Snapshot kept=RelationshipExclusions.snapshot(activity,following.owner);
            if(!kept.valid)return;
            boolean protectedNow=kept.contains(account.id);
            boolean canKeep=protectedNow||following.directory.contains(account.id);
            long snapshotTime=completedAt;
            List<String> choices=new ArrayList<>();
            choices.add(tr("Verify this account directly","אמת את המשתמש ישירות"));
            choices.add(tr("Open native profile","פתח פרופיל באינסטגרם"));
            choices.add(tr("Refresh both lists for comparison","רענן את שתי הרשימות"));
            if(canKeep)choices.add(protectedNow?tr("Remove from protected list","הסר מרשימת ההחרגות"):
                    tr("Always keep following","להמשיך לעקוב בכל מקרה"));
            new AlertDialog.Builder(activity).setTitle("@"+account.name)
                    .setItems(choices.toArray(new String[0]),(d,which)->{
                if(!ready()||completedAt!=snapshotTime)return;
                RelationshipExclusions.Snapshot now=RelationshipExclusions.snapshot(activity,following.owner);
                if(!now.valid||now.contains(account.id)!=protectedNow)return;
                if(which==0)checkAccount(account);
                else if(which==1)openProfile(account,false);
                else if(which==2)begin(account.id,account.name);
                else if(canKeep&&recent())saveProtection(account.id,account.name,!protectedNow);
                else Toast.makeText(activity,tr("Refresh first","רענן את הרשימות תחילה"),Toast.LENGTH_SHORT).show();
            }).setNegativeButton(android.R.string.cancel,null).show();
        }
        void saveProtection(String id,String name,boolean keep){
            if(!current()||stage!=0||unfollow.running())return;
            if(keep&&(!recent()||!following.directory.contains(id)))return;
            boolean ok=RelationshipExclusions.set(activity,following.owner,id,name,keep);
            Toast.makeText(activity,ok?tr("Saved locally","נשמר בטלפון"):
                    tr("Could not confirm save","לא ניתן לאשר שהבחירה נשמרה"),Toast.LENGTH_SHORT).show();
            offset=0;render();
        }
        void manageProtected(){
            if(!current()||stage!=0||unfollow.running())return;
            RelationshipExclusions.Snapshot kept=RelationshipExclusions.snapshot(activity,following.owner);
            if(!kept.valid){render();return;}
            List<Map.Entry<String,String>> entries=new ArrayList<>(kept.entries.entrySet());
            entries.sort(Comparator.comparing(Map.Entry<String,String>::getValue).thenComparing(Map.Entry::getKey));
            String[] names=new String[entries.size()];
            for(int i=0;i<entries.size();i++){
                Map.Entry<String,String> entry=entries.get(i);
                FollowingDirectory.Account live=ready()?following.directory.find(entry.getKey()):null;
                if(live==null&&ready())live=followers.directory.find(entry.getKey());
                names[i]="@"+(live==null?entry.getValue():live.name)
                        +(live==null?tr(" (saved name)"," (שם שנשמר)"):"");
            }
            AlertDialog.Builder builder=new AlertDialog.Builder(activity)
                    .setTitle(tr("Always keep following","אנשים שארצה להמשיך לעקוב אחריהם"))
                    .setNegativeButton(android.R.string.cancel,null);
            if(entries.isEmpty())builder.setMessage(tr("No protected accounts yet.","אין עדיין חשבונות מוחרגים."));
            else builder.setItems(names,(d,which)->{
                if(!current()||stage!=0)return;
                Map.Entry<String,String> entry=entries.get(which);
                new AlertDialog.Builder(activity).setTitle(names[which])
                        .setMessage(tr("Remove this local exclusion? This does not unfollow the account.",
                                "להסיר את ההחרגה המקומית? הפעולה אינה מסירה מעקב באינסטגרם."))
                        .setPositiveButton(android.R.string.ok,(confirm,unused)->{
                            if(current()&&stage==0)saveProtection(entry.getKey(),entry.getValue(),false);
                        }).setNegativeButton(android.R.string.cancel,null).show();
            });
            builder.show();
        }
        void openProfile(FollowingDirectory.Account account,boolean verified){
            if(unfollow.running())return;
            if(!(verified?individualRecent(account.id):recent()||individualRecent(account.id))){
                Toast.makeText(activity,tr("Refresh before opening this result.","רענן את הרשימות לפני פתיחת התוצאה."),Toast.LENGTH_LONG).show();
                return;
            }
            FollowingDirectory.Account now=following.directory.find(account.id);
            if(now==null)now=followers.directory.find(account.id);
            if(now==null||FeedMuteRules.id(now.id)==null)return;
            try{
                // The frozen native ViewProfileUrlHandler supports id + id_type=igid.
                // Do not navigate by a potentially reassigned username.
                Intent intent=new Intent(Intent.ACTION_VIEW,
                        Uri.parse("instagram://user").buildUpon().appendQueryParameter("id",now.id)
                                .appendQueryParameter("id_type","igid").build());
                intent.setPackage(activity.getPackageName());
                activity.startActivity(intent);
                dialog.dismiss();
            } catch(RuntimeException error){
                Toast.makeText(activity,tr("Profile could not be opened. Search for the username in Instagram.",
                        "לא ניתן לפתוח את הפרופיל. חפש את שם המשתמש באינסטגרם."),Toast.LENGTH_LONG).show();
            }
        }
    }
}
