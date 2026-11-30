package com.feurstagram.extension;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.text.*;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;

/** Search the native following directory. Only individual local selections are supported. */
final class FeedMuteSettings {
    private FeedMuteSettings(){}
    static void show(Context context){
        Activity a=Activities.forContext(context);
        if(a==null||!Activities.hasWindow(a))return;
        try{new Screen(a).show();}
        catch(RuntimeException error){Toast.makeText(a,tr(a,"Could not open feed settings.","לא ניתן לפתוח את ניהול הפיד."),Toast.LENGTH_SHORT).show();}
    }
    private static final class Screen {
        final Activity a;
        final Settings.Page page;
        final Dialog dialog;
        final LinearLayout rows;
        final TextView status,count,viewedCount;
        final EditText search;
        final Button load,mode,prev,next,viewedFilter;
        final FollowingAccountLoader loader;
        boolean hiddenOnly;
        int offset;
        Screen(Activity activity){
            a=activity;page=Settings.newPage(a);
            Settings.addPageTitle(page,tr(a,"Manage following feed","ניהול פיד הנעקבים"),
                tr(a,"Choose specific accounts to hide locally. You still follow them, and their Stories and messages remain available.",
                "בחר חשבונות ספציפיים להסתרה מהפיד בלבד. המעקב אחריהם, הסטורי וההודעות נשארים ללא שינוי."));
            dialog=Settings.newPageDialog(a,page.root);
            loader=new FollowingAccountLoader(a,this::render);
            CabessaUi.Palette palette=CabessaUi.colors(a);
            status=new TextView(a);Settings.body(status);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            page.content.addView(status);
            viewedCount=new TextView(a);Settings.body(viewedCount);page.content.addView(viewedCount);
            viewedFilter=CabessaUi.secondaryButton(a,tr(a,"Hide marked posts","הסתר פוסטים שסומנו כנצפו"));
            page.content.addView(viewedFilter);
            viewedFilter.setOnClickListener(v->{
                if(!loader.current())return;
                FeedPostState.Snapshot state=FeedPostState.snapshot(a,loader.owner);
                if(!state.valid)return;
                boolean ok=FeedPostState.setFilter(a,loader.owner,!state.hideViewed);
                Toast.makeText(a,ok?tr(a,"Saved. Refresh the feed to apply.","נשמר. רענן את הפיד כדי להחיל."):tr(a,"Could not save.","לא ניתן לשמור."),Toast.LENGTH_SHORT).show();render();
            });
            load=CabessaUi.primaryButton(a,tr(a,"Load all following","טען את כל הנעקבים"));
            page.content.addView(load);
            load.setOnClickListener(v->{if(loader.running())loader.stop();else if(loader.directory.complete()){offset=0;loader.refresh();}else loader.start();});
            search=new EditText(a);search.setSingleLine(true);search.setHint(tr(a,"Search username","חיפוש שם משתמש"));
            search.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            search.setTextDirection(View.TEXT_DIRECTION_LTR);search.setTextColor(palette.text);search.setHintTextColor(palette.secondary);
            search.setBackground(CabessaUi.rounded(a,palette.raised,8));search.setBackgroundTintList(null);
            search.setMinimumHeight(Settings.dp(a,48));search.setPadding(Settings.dp(a,12),Settings.dp(a,8),Settings.dp(a,12),Settings.dp(a,8));
            page.content.addView(search);
            search.addTextChangedListener(new TextWatcher(){
                public void beforeTextChanged(CharSequence s,int st,int c,int after){}
                public void onTextChanged(CharSequence s,int st,int before,int c){offset=0;render();}
                public void afterTextChanged(Editable e){}
            });
            mode=CabessaUi.secondaryButton(a,tr(a,"Show hidden accounts","הצג חשבונות מוסתרים"));
            page.content.addView(mode);mode.setOnClickListener(v->{hiddenOnly=!hiddenOnly;offset=0;render();});
            count=new TextView(a);Settings.body(count);page.content.addView(count);
            rows=new LinearLayout(a);rows.setOrientation(LinearLayout.VERTICAL);page.content.addView(rows);
            LinearLayout nav=new LinearLayout(a);nav.setOrientation(LinearLayout.HORIZONTAL);
            prev=CabessaUi.secondaryButton(a,tr(a,"Previous","הקודם"));next=CabessaUi.secondaryButton(a,tr(a,"Next","הבא"));
            nav.addView(prev,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            nav.addView(next,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            page.content.addView(nav);prev.setOnClickListener(v->{offset=Math.max(0,offset-50);render();});next.setOnClickListener(v->{offset+=50;render();});
            Button close=page.addAction(CabessaUi.secondaryButton(a,tr(a,"Done","סיום")));
            close.setOnClickListener(v->dialog.dismiss());dialog.setOnDismissListener(d->loader.close());
        }
        void show(){render();dialog.show();}
        void render(){
            boolean current=loader.current();
            FollowingDirectory d=loader.directory;
            Map<String,String> hidden=current?ScopedFeedMutes.hidden(a,loader.owner):Collections.emptyMap();
            Set<String> legacy=current?new HashSet<>(FeedMutes.hidden(a)):Collections.emptySet();
            Set<String> oldIds=new HashSet<>(),oldNames=new HashSet<>();
            for(String rule:legacy){String id=FeedMuteRules.ruleId(rule);if(id!=null)oldIds.add(id);else if(FeedMuteRules.ruleName(rule)!=null)oldNames.add(FeedMuteRules.ruleName(rule));}
            String state=!current?tr(a,"Account unavailable. Reopen from the signed-in account.","החשבון אינו זמין. פתח מחדש מתוך החשבון המחובר."):
                d.complete()?tr(a,"All pages received: ","כל העמודים שהשרת החזיר נטענו: ")+d.size():
                loader.running()?tr(a,"Loading, not complete: ","טוען, הרשימה עדיין חלקית: ")+d.size():
                d.failed()?tr(a,"Loading stopped. The list is partial: ","הטעינה נעצרה. הרשימה חלקית: ")+d.size():
                tr(a,"Not complete. Load the following directory: ","הרשימה עדיין לא מלאה. טען את רשימת הנעקבים: ")+d.size();
            if(!legacy.isEmpty())state+="\n"+tr(a,"Old selections are preserved but must be selected again for this account.","בחירות קודמות נשמרו אך יש לבחור אותן מחדש עבור החשבון הזה.");
            if(current&&d.failed()){
                String reason=d.problem();
                state+="\n"+("timeout".equals(reason)?tr(a,"Request timed out. You can retry.","תם זמן ההמתנה. ניתן לנסות שוב."):
                    "request_failed".equals(reason)?tr(a,"The native request failed. No automatic retry.","הבקשה נכשלה. אין ניסיון אוטומטי נוסף."):
                    tr(a,"The list could not be verified as complete.","לא ניתן היה לאמת שהרשימה מלאה."));
            }
            status.setText(state);
            FeedPostState.Snapshot seen=FeedPostState.snapshot(a,current?loader.owner:null);
            viewedCount.setText(seen.valid?tr(a,"Manually marked as viewed: ","סומנו כנצפו באופן ידני: ")+seen.viewed.size():tr(a,"Viewed history unavailable","היסטוריית צפייה אינה זמינה"));
            viewedFilter.setEnabled(current&&seen.valid);
            viewedFilter.setText(seen.hideViewed?tr(a,"Show marked posts too","הצג גם פוסטים שסומנו"):tr(a,"Hide marked posts","הסתר פוסטים שסומנו כנצפו"));
            load.setEnabled(current);load.setText(loader.running()?tr(a,"Stop loading","עצור טעינה"):d.complete()?tr(a,"Refresh list","רענן רשימה"):d.size()>0?tr(a,"Continue loading","המשך טעינה"):tr(a,"Load all following","טען את כל הנעקבים"));
            mode.setText(hiddenOnly?tr(a,"Show following","הצג נעקבים"):tr(a,"Show hidden accounts","הצג חשבונות מוסתרים"));
            List<FollowingDirectory.Account> result=new ArrayList<>();
            if(current&&hiddenOnly){
                String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);if(q.startsWith("@"))q=q.substring(1);
                for(Map.Entry<String,String> entry:hidden.entrySet()){
                    FollowingDirectory.Account account=d.find(entry.getKey());
                    if(account==null)account=new FollowingDirectory.Account(entry.getKey(),entry.getValue());
                    if(account.name.contains(q))result.add(account);
                }
                result.sort(Comparator.comparing(x->x.name));
            } else if(current)result=d.search(search.getText().toString());
            if(offset>=result.size())offset=result.isEmpty()?0:((result.size()-1)/50)*50;
            int end=Math.min(result.size(),offset+50);
            count.setText(tr(a,"Hidden: ","מוסתרים: ")+hidden.size()+"  ·  "+(result.isEmpty()?"0":(offset+1)+"–"+end)+" / "+result.size());
            rows.removeAllViews();
            if(result.isEmpty())Settings.makeRow(a,rows,tr(a,hiddenOnly?"No matching hidden accounts":"No matching loaded accounts",hiddenOnly?"אין חשבונות מוסתרים מתאימים":"אין חשבונות מתאימים ברשימה שנטענה"),null);
            for(int i=offset;i<end;i++){
                FollowingDirectory.Account account=result.get(i);boolean isHidden=hidden.containsKey(account.id);
                String note=isHidden?tr(a,"Hidden from feed","מוסתר מהפיד"):oldIds.contains(account.id)?tr(a,"Previously selected","הוסתר בעבר"):oldNames.contains(account.name)?tr(a,"Old username match; confirm identity","שם משתמש מבחירה קודמת; ודא שזה החשבון הנכון"):null;
                LinearLayout row=Settings.makeRow(a,rows,"@"+account.name,note);
                TextView name=(TextView)((LinearLayout)row.getChildAt(0)).getChildAt(0);
                name.setTextDirection(View.TEXT_DIRECTION_LTR);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);
                Button action=CabessaUi.secondaryButton(a,isHidden?tr(a,"Show","הצג"):tr(a,"Hide","הסתר"));
                action.setContentDescription((isHidden?tr(a,"Show @","הצג את @"):tr(a,"Hide @","הסתר את @"))+account.name);
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);params.setMarginStart(Settings.dp(a,12));row.addView(action,params);
                action.setOnClickListener(v->{
                    if(!loader.current()||(!isHidden&&!d.contains(account.id))) {render();return;}
                    if(ScopedFeedMutes.set(a,loader.owner,account.id,account.name,!isHidden)){
                        Toast.makeText(a,tr(a,"Saved. Refresh the feed to apply.","נשמר. רענן את הפיד כדי להחיל."),Toast.LENGTH_SHORT).show();render();
                    }else Toast.makeText(a,tr(a,"Could not save the selection.","לא ניתן לשמור את הבחירה."),Toast.LENGTH_LONG).show();
                });
            }
            Settings.sealGroup(a,rows);prev.setEnabled(offset>0);next.setEnabled(end<result.size());
        }
    }
    private static String tr(Context c,String en,String he){return Settings.label(c,en,he);}
}
