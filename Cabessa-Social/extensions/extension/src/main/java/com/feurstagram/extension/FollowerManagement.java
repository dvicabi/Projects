package com.feurstagram.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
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

/** A user-initiated, account-local read-only comparison. All account mutations remain native. */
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
        RelationshipStatusEvidence.Result individualResult;
        String checkedId,checkedName;
        long checkedAt;
        boolean checkedUnknown;
        final TextView state, summary, verification, results;
        final EditText search;
        final Button scan, mode, previous, next, protectedFilter, protectedList;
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
                    tr("Compare your own account. Nothing is unfollowed automatically.",
                            "השוואת החשבון שלך. אין הסרת מעקב אוטומטית."));
            dialog = Settings.newPageDialog(activity, page.root);
            state = body();
            state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            summary = body();
            verification = body();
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
            protectedFilter=CabessaUi.secondaryButton(activity,tr("Show protected","הצג מוחרגים"));
            page.content.addView(protectedFilter);
            protectedFilter.setOnClickListener(v->{showProtected=!showProtected;offset=0;render();});
            protectedList=CabessaUi.secondaryButton(activity,tr("Always keep following","אנשים שארצה להמשיך לעקוב אחריהם"));
            page.content.addView(protectedList);
            protectedList.setOnClickListener(v->manageProtected());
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
            dialog.setOnDismissListener(d -> {
                closed = true; stage = 0; individual.close(); following.close(); followers.close();
                following.directory.reset(); followers.directory.reset();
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
            if(!current() || stage!=0) return;
            individual.cancel();clearIndividual();
            completedAt=0; targetId=id; targetName=name; offset=0;
            following.directory.reset(); followers.directory.reset();
            stage=1; following.start(); render();
        }
        void stop() {
            stage=0; completedAt=0; following.stop(); followers.stop(); render();
        }
        void changed() {
            if(closed) return;
            if(!current()) {
                // Leaving the account screen invalidates even a completed snapshot.
                // Clear directories before callbacks so old owner data is not rendered.
                boolean active=stage!=0;
                individual.cancel();clearIndividual();
                stage=0; completedAt=0; targetId=null; targetName=null; offset=0;
                following.directory.reset(); followers.directory.reset();
                if(active){following.stop(); followers.stop();}
            } else if(stage==1 && !following.running()) {
                if(following.directory.complete() && !following.directory.failed()) {
                    stage=2; followers.start();
                } else stage=0;
            } else if(stage==2 && !followers.running()) {
                stage=0;
                if(RelationshipComparison.ready(following.directory, followers.directory))
                    completedAt=SystemClock.elapsedRealtime();
            }
            render();
        }
        boolean ready() {
            return current() && stage==0 && completedAt>0
                    && RelationshipComparison.ready(following.directory,followers.directory);
        }
        boolean recent() { return ready() && SystemClock.elapsedRealtime()-completedAt<=300000; }
        void clearIndividual(){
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
            if(!ready()||individual.running())return;
            clearIndividual();checkedId=account.id;checkedName=account.name;
            boolean started=individual.start(account.id,result->{
                if(!ready()||!account.id.equals(checkedId)){clearIndividual();render();return;}
                individualResult=result;checkedUnknown=result==null;
                checkedAt=result==null?0:SystemClock.elapsedRealtime();render();
            });
            if(!started)checkedUnknown=true;
            render();
        }
        void render() {
            if(closed) return;
            boolean active=current(), ready=ready();
            RelationshipExclusions.Snapshot kept=active?RelationshipExclusions.snapshot(activity,following.owner):null;
            boolean exclusionsValid=kept!=null&&kept.valid;
            protectedList.setEnabled(exclusionsValid&&stage==0&&!individual.running());
            protectedList.setText(tr("Always keep following","אנשים שארצה להמשיך לעקוב אחריהם")+
                    (exclusionsValid?" ("+kept.entries.size()+")":""));
            protectedFilter.setVisibility(selected==RelationshipComparison.Mode.NOT_FOLLOWING_BACK?View.VISIBLE:View.GONE);
            protectedFilter.setEnabled(ready&&exclusionsValid);
            protectedFilter.setText(showProtected?tr("Hide protected","הסתר מוחרגים"):tr("Show protected","הצג מוחרגים"));
            scan.setEnabled(active);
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
            verification.setText(individualLabel());
            rows.removeAllViews();
            previous.setEnabled(false); next.setEnabled(false);
            if(!ready) { results.setText(""); return; }
            int nonreciprocal=RelationshipComparison.select(following.directory,followers.directory,
                    RelationshipComparison.Mode.NOT_FOLLOWING_BACK,"").size();
            int fans=RelationshipComparison.select(following.directory,followers.directory,
                    RelationshipComparison.Mode.NOT_FOLLOWED_BACK,"").size();
            int mutual=following.directory.size()-nonreciprocal;
            summary.setText(tr("Following: ","נעקבים: ")+following.directory.size()
                    +"   "+tr("Followers: ","עוקבים: ")+followers.directory.size()
                    +"\n"+tr("Not following back: ","לא עוקבים בחזרה: ")+nonreciprocal
                    +"   "+tr("Mutual: ","הדדי: ")+mutual
                    +"\n"+tr("You don't follow back: ","אתה לא עוקב בחזרה: ")+fans);
            if(targetId!=null) {
                RelationshipComparison.Mode found=RelationshipComparison.relationship(following.directory,followers.directory,targetId);
                FollowingDirectory.Account now=following.directory.find(targetId);
                if(now==null) now=followers.directory.find(targetId);
                if(checkedId==null)verification.setText(tr("Recheck: ","בדיקה חוזרת: ")+"@"+(now==null?targetName:now.name)+" — "+
                        (found==null?tr("Not present in either completed list","לא נמצא באף אחת מהרשימות המלאות"):modeLabel(found)));
            }
            List<FollowingDirectory.Account> matches=new ArrayList<>(RelationshipComparison.select(following.directory,followers.directory,selected,search.getText().toString()));
            if(exclusionsValid&&!showProtected&&selected==RelationshipComparison.Mode.NOT_FOLLOWING_BACK)
                matches.removeIf(account->kept.contains(account.id));
            if(offset>=matches.size()) offset=Math.max(0, ((matches.size()-1)/PAGE_SIZE)*PAGE_SIZE);
            int end=Math.min(matches.size(),offset+PAGE_SIZE);
            results.setText(matches.isEmpty()?tr("No matches","אין תוצאות"):tr("Matches: ","תוצאות: ")+matches.size()+" ("+(offset+1)+"–"+end+")");
            for(int i=offset;i<end;i++){
                FollowingDirectory.Account account=matches.get(i);
                boolean isProtected=exclusionsValid&&kept.contains(account.id);
                String note=modeLabel(selected)+(isProtected?" · "+tr("Protected","מוחרג מרשימת הבדיקה"):"");
                if(individualRecent(account.id))note+="\n"+individualLabel();
                else if(account.id.equals(checkedId)&&checkedUnknown)note+="\n"+tr("Direct check unavailable","לא ניתן לאמת ישירות");
                LinearLayout row=Settings.makeRow(activity,rows,"@"+account.name,note);
                Button action=CabessaUi.textButton(activity,tr("Check / open","בדיקה / פרופיל"));
                row.addView(action);action.setEnabled(exclusionsValid&&!individual.running());action.setOnClickListener(v -> actions(account));
                if(exclusionsValid)row.setOnClickListener(v -> actions(account));
            }
            Settings.sealGroup(activity,rows);
            previous.setEnabled(offset>0); next.setEnabled(end<matches.size());
        }
        void actions(FollowingDirectory.Account account) {
            if(!ready()||individual.running())return;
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
                else if(which==1)openProfile(account);
                else if(which==2)begin(account.id,account.name);
                else if(canKeep&&recent())saveProtection(account.id,account.name,!protectedNow);
                else Toast.makeText(activity,tr("Refresh first","רענן את הרשימות תחילה"),Toast.LENGTH_SHORT).show();
            }).setNegativeButton(android.R.string.cancel,null).show();
        }
        void saveProtection(String id,String name,boolean keep){
            if(!current()||stage!=0)return;
            if(keep&&(!recent()||!following.directory.contains(id)))return;
            boolean ok=RelationshipExclusions.set(activity,following.owner,id,name,keep);
            Toast.makeText(activity,ok?tr("Saved locally","נשמר בטלפון"):
                    tr("Could not confirm save","לא ניתן לאשר שהבחירה נשמרה"),Toast.LENGTH_SHORT).show();
            offset=0;render();
        }
        void manageProtected(){
            if(!current()||stage!=0)return;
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
        void openProfile(FollowingDirectory.Account account) {
            if(!recent()){
                Toast.makeText(activity,tr("Refresh before opening this result.","רענן את הרשימות לפני פתיחת התוצאה."),Toast.LENGTH_LONG).show();
                return;
            }
            FollowingDirectory.Account now=following.directory.find(account.id);
            if(now==null)now=followers.directory.find(account.id);
            if(now==null||!account.name.equals(now.name))return;
            try{
                Intent intent=new Intent(Intent.ACTION_VIEW,
                        Uri.parse("instagram://user").buildUpon().appendQueryParameter("username",now.name).build());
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
