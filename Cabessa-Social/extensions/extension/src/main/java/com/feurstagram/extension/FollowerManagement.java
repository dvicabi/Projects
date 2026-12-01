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
import java.util.List;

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
        final TextView state, summary, verification, results;
        final EditText search;
        final Button scan, mode, previous, next;
        final LinearLayout rows;
        RelationshipComparison.Mode selected = RelationshipComparison.Mode.NOT_FOLLOWING_BACK;
        int stage, offset;
        long completedAt;
        String targetId, targetName;
        boolean closed;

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
            dialog.setOnDismissListener(d -> {
                closed = true; stage = 0; following.close(); followers.close();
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
        void render() {
            if(closed) return;
            boolean active=current(), ready=ready();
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
            state.setText(message);
            verification.setText("");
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
                verification.setText(tr("Recheck: ","בדיקה חוזרת: ")+"@"+(now==null?targetName:now.name)+" — "+
                        (found==null?tr("Not present in either completed list","לא נמצא באף אחת מהרשימות המלאות"):modeLabel(found)));
            }
            List<FollowingDirectory.Account> matches=RelationshipComparison.select(following.directory,followers.directory,selected,search.getText().toString());
            if(offset>=matches.size()) offset=Math.max(0, ((matches.size()-1)/PAGE_SIZE)*PAGE_SIZE);
            int end=Math.min(matches.size(),offset+PAGE_SIZE);
            results.setText(matches.isEmpty()?tr("No matches","אין תוצאות"):tr("Matches: ","תוצאות: ")+matches.size()+" ("+(offset+1)+"–"+end+")");
            for(int i=offset;i<end;i++){
                FollowingDirectory.Account account=matches.get(i);
                LinearLayout row=Settings.makeRow(activity,rows,"@"+account.name,modeLabel(selected));
                Button action=CabessaUi.textButton(activity,tr("Check / open","בדיקה / פרופיל"));
                row.addView(action); action.setOnClickListener(v -> actions(account));
                row.setOnClickListener(v -> actions(account));
            }
            Settings.sealGroup(activity,rows);
            previous.setEnabled(offset>0); next.setEnabled(end<matches.size());
        }
        void actions(FollowingDirectory.Account account) {
            if(!ready()) return;
            String[] options={tr("Recheck both lists for this account","בדוק שוב את המשתמש"),
                    tr("Open native profile","פתח פרופיל באינסטגרם")};
            new AlertDialog.Builder(activity).setTitle("@"+account.name).setItems(options,(d,which)->{
                if(!ready())return;
                if(which==0)begin(account.id,account.name);
                else openProfile(account);
            }).setNegativeButton(android.R.string.cancel,null).show();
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
