package com.feurstagram.extension;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.text.*;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;

/** Account-local post and Story selections, backed by the native following directory. */
final class FeedMuteSettings {
    private FeedMuteSettings(){}
    static void showForView(View view){
        Activity owner=Activities.forViewStrict(view);
        if(owner!=null)show(owner);
    }
    static void show(Context context){
        Activity a=Activities.unwrap(context);
        if(a==null||!Activities.hasWindow(a))return;
        try{new Screen(a).show();}
        catch(RuntimeException error){Toast.makeText(a,tr(a,"Could not open content settings.","לא ניתן לפתוח את ניהול התוכן."),Toast.LENGTH_SHORT).show();}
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
            Settings.addPageTitle(page,tr(a,"Manage my content","ניהול התוכן שלי"),
                tr(a,"Choose what to hide from each account you follow.",
                "בחר מה להסתיר מכל חשבון שאתה עוקב אחריו."));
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
            load.setOnClickListener(v->{if(loader.running())loader.stop();else if(loader.directory.complete()||loader.directory.restartRequired()){offset=0;loader.refresh();}else loader.start();});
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
            TextView explanation=new TextView(a);Settings.body(explanation);
            explanation.setText(tr(a,"Checked means hidden. Both changes the two choices together. Choices are saved on this phone separately for each signed-in account. Following and messages stay available.",
                "סימון פירושו הסתרה. ״שניהם״ משנה את שתי הבחירות יחד. הבחירות נשמרות בטלפון, בנפרד לכל חשבון מחובר. המעקב וההודעות נשארים זמינים."));
            page.content.addView(explanation);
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
            ScopedContentMutes.Snapshot selections=ScopedContentMutes.snapshot(a,current?loader.owner:null);
            Map<String,String> feed=selections.feed,stories=selections.stories;
            Map<String,String> hidden=new LinkedHashMap<>(feed);hidden.putAll(stories);
            Set<String> legacy=current?new HashSet<>(FeedMutes.hidden(a)):Collections.emptySet();
            Set<String> oldIds=new HashSet<>(),oldNames=new HashSet<>();
            for(String rule:legacy){String id=FeedMuteRules.ruleId(rule);if(id!=null)oldIds.add(id);else if(FeedMuteRules.ruleName(rule)!=null)oldNames.add(FeedMuteRules.ruleName(rule));}
            String state=!current?tr(a,"Account unavailable. Reopen from the signed-in account.","החשבון אינו זמין. פתח מחדש מתוך החשבון המחובר."):
                d.complete()?tr(a,"All pages received: ","כל העמודים שהשרת החזיר נטענו: ")+d.size():
                loader.running()?tr(a,"Loading, not complete: ","טוען, הרשימה עדיין חלקית: ")+d.size():
                d.failed()?tr(a,"Loading stopped. The list is partial: ","הטעינה נעצרה. הרשימה חלקית: ")+d.size():
                tr(a,"Not complete. Load the following directory: ","הרשימה עדיין לא מלאה. טען את רשימת הנעקבים: ")+d.size();
            if(!legacy.isEmpty())state+="\n"+tr(a,"Old selections are preserved but must be selected again for this account.","בחירות קודמות נשמרו אך יש לבחור אותן מחדש עבור החשבון הזה.");
            if(current&&!selections.valid)state+="\n"+(ScopedContentMutes.restartRequired(loader.owner)?
                tr(a,"The last save could not be verified. Restart the app before changing these choices again.",
                    "לא ניתן לאמת את השמירה האחרונה. הפעל את האפליקציה מחדש לפני שינוי נוסף של הבחירות."):
                tr(a,"Saved choices could not be read. Changes are unavailable; reopen this screen to retry.",
                    "לא ניתן לקרוא את הבחירות השמורות. השינויים אינם זמינים; פתח מחדש את המסך כדי לנסות שוב."));
            if(current&&d.failed()){
                String reason=d.problem();
                state+="\n"+("timeout".equals(reason)?tr(a,"Request timed out. You can retry.","תם זמן ההמתנה. ניתן לנסות שוב."):
                    "request_failed".equals(reason)?tr(a,"The native request failed. No automatic retry.","הבקשה נכשלה. אין ניסיון אוטומטי נוסף."):
                    "no_progress".equals(reason)?tr(a,"Several pages added no accounts. Continue only when you choose to retry.","כמה עמודים לא הוסיפו חשבונות. אפשר להמשיך בניסיון נוסף לפי בחירתך."):
                    d.restartRequired()?tr(a,"The local loading limit was reached. The list remains partial; refresh starts a new load.","הגעת למגבלת הטעינה המקומית. הרשימה נשארת חלקית; רענון מתחיל טעינה חדשה."):
                    tr(a,"The list could not be verified as complete.","לא ניתן היה לאמת שהרשימה מלאה."));
            }
            status.setText(state);
            FeedPostState.Snapshot seen=FeedPostState.snapshot(a,current?loader.owner:null);
            viewedCount.setText(seen.valid?tr(a,"Manually marked as viewed: ","סומנו כנצפו באופן ידני: ")+seen.viewed.size():
                current&&FeedPostState.restartRequired(loader.owner)?
                    tr(a,"The last history save could not be verified. Restart the app before changing it again.","לא ניתן לאמת את שמירת היסטוריית הצפייה. הפעל מחדש את האפליקציה לפני שינוי נוסף."):
                    tr(a,"Viewed history unavailable. Reopen this screen to retry.","היסטוריית הצפייה אינה זמינה. פתח מחדש את המסך כדי לנסות שוב."));
            viewedFilter.setEnabled(current&&seen.valid);
            viewedFilter.setText(seen.hideViewed?tr(a,"Show marked posts too","הצג גם פוסטים שסומנו"):tr(a,"Hide marked posts","הסתר פוסטים שסומנו כנצפו"));
            load.setEnabled(current);load.setText(loader.running()?tr(a,"Stop loading","עצור טעינה"):d.complete()||d.restartRequired()?tr(a,"Refresh list","רענן רשימה"):d.size()>0?tr(a,"Continue loading","המשך טעינה"):tr(a,"Load all following","טען את כל הנעקבים"));
            mode.setText(hiddenOnly?tr(a,"Show following","הצג נעקבים"):tr(a,"Show hidden accounts","הצג חשבונות מוסתרים"));
            mode.setEnabled(current&&selections.valid);
            List<FollowingDirectory.Account> result=new ArrayList<>();
            if(current&&selections.valid&&hiddenOnly){
                String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);if(q.startsWith("@"))q=q.substring(1);
                for(Map.Entry<String,String> entry:hidden.entrySet()){
                    FollowingDirectory.Account account=d.find(entry.getKey());
                    if(account==null)account=new FollowingDirectory.Account(entry.getKey(),entry.getValue());
                    if(account.name.contains(q))result.add(account);
                }
                result.sort(Comparator.comparing(x->x.name));
            } else if(current&&!hiddenOnly)result=d.search(search.getText().toString());
            if(offset>=result.size())offset=result.isEmpty()?0:((result.size()-1)/50)*50;
            int end=Math.min(result.size(),offset+50);
            count.setText(current&&selections.valid?
                tr(a,"Hidden from feed: ","מוסתרים מהפיד: ")+feed.size()+"  ·  "+tr(a,"Stories: ","מסטורי: ")+stories.size()+"\n"+
                tr(a,"Accounts shown: ","חשבונות מוצגים: ")+(result.isEmpty()?"0":(offset+1)+"–"+end)+" / "+result.size():
                tr(a,"Saved choices unavailable","הבחירות השמורות אינן זמינות"));
            rows.removeAllViews();
            if(result.isEmpty())Settings.makeRow(a,rows,current&&selections.valid?
                tr(a,hiddenOnly?"No matching hidden accounts":"No matching loaded accounts",hiddenOnly?"אין חשבונות מוסתרים מתאימים":"אין חשבונות מתאימים ברשימה שנטענה"):
                tr(a,"Choices cannot be displayed right now","לא ניתן להציג את הבחירות כרגע"),null);
            for(int i=offset;i<end;i++){
                FollowingDirectory.Account account=result.get(i);
                boolean feedHidden=feed.containsKey(account.id),storyHidden=stories.containsKey(account.id);
                String note=!selections.valid?tr(a,"Saved choices unavailable","הבחירות השמורות אינן זמינות"):
                    feedHidden&&storyHidden?tr(a,"Posts and Stories hidden","פוסטים וסטורי מוסתרים"):
                    feedHidden?tr(a,"Feed posts hidden","פוסטים בפיד מוסתרים"):
                    storyHidden?tr(a,"Stories hidden","סטורי מוסתר"):
                    oldIds.contains(account.id)?tr(a,"Previously selected for feed","נבחר בעבר להסתרה מהפיד"):
                    oldNames.contains(account.name)?tr(a,"Old username match; confirm identity","שם משתמש מבחירה קודמת; ודא שזה החשבון הנכון"):
                    tr(a,"No hiding selected","לא נבחרה הסתרה");
                if(selections.valid&&!d.contains(account.id))note+="\n"+(d.complete()?
                    tr(a,"Not in the current following list. You can clear existing choices.",
                        "החשבון אינו ברשימת הנעקבים הנוכחית. ניתן לבטל הסתרות קיימות."):
                    tr(a,"Load the following list to select more hiding options.",
                        "טען את רשימת הנעקבים כדי לבחור אפשרויות הסתרה נוספות."));
                LinearLayout card=new LinearLayout(a);card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(0,Settings.dp(a,8),0,Settings.dp(a,8));
                rows.addView(card,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
                LinearLayout row=Settings.makeRow(a,card,"@"+account.name,note);
                row.setMinimumHeight(0);row.setPadding(0,Settings.dp(a,4),0,Settings.dp(a,4));
                TextView name=(TextView)((LinearLayout)row.getChildAt(0)).getChildAt(0);
                name.setTextDirection(View.TEXT_DIRECTION_LTR);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);
                ChoiceRow choices=new ChoiceRow(a);card.addView(choices,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
                addChoice(choices,account,ScopedContentMutes.Target.FEED,feedHidden,current&&selections.valid,
                    tr(a,"Feed","פיד"),tr(a,"Hide feed posts from @","הסתר פוסטים בפיד של @"));
                addChoice(choices,account,ScopedContentMutes.Target.STORY,storyHidden,current&&selections.valid,
                    tr(a,"Stories","סטורי"),tr(a,"Hide Stories from @","הסתר סטורי של @"));
                addChoice(choices,account,ScopedContentMutes.Target.BOTH,feedHidden&&storyHidden,current&&selections.valid,
                    tr(a,"Both","שניהם"),tr(a,"Hide both posts and Stories from @","הסתר פוסטים וסטורי של @"));
            }
            Settings.sealGroup(a,rows);prev.setEnabled(offset>0);next.setEnabled(end<result.size());
        }
        void addChoice(ChoiceRow choices,FollowingDirectory.Account account,ScopedContentMutes.Target target,
                       boolean checked,boolean available,String label,String description){
            CabessaUi.Palette palette=CabessaUi.colors(a);
            CheckBox box=new CheckBox(a);box.setText(label);box.setTextSize(14);
            box.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
                new int[]{palette.secondary,palette.text}));
            box.setButtonTintList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{android.R.attr.state_checked},new int[]{}},
                new int[]{palette.secondary,palette.primary,palette.secondary}));
            box.setBackground(CabessaUi.rowBackground(a,false));box.setBackgroundTintList(null);
            box.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);box.setMinimumHeight(Settings.dp(a,48));
            box.setMinWidth(0);box.setMinimumWidth(0);box.setPaddingRelative(Settings.dp(a,4),Settings.dp(a,8),Settings.dp(a,4),Settings.dp(a,8));
            box.setContentDescription(description+account.name);box.setSaveEnabled(false);
            box.setChecked(checked);box.setEnabled(available&&(checked||loader.directory.contains(account.id)));
            choices.addView(box,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
            box.setOnClickListener(v->{
                boolean hide=box.isChecked();
                if(!loader.current()||(hide&&!loader.directory.contains(account.id))){render();return;}
                boolean saved=ScopedContentMutes.set(a,loader.owner,account.id,account.name,target,hide);
                Toast.makeText(a,saved?tr(a,"Saved. Refresh content to apply.","נשמר. רענן את התוכן כדי להחיל."):
                    tr(a,"Could not confirm that your choice was saved.","לא ניתן לאשר שהבחירה נשמרה."),saved?Toast.LENGTH_SHORT:Toast.LENGTH_LONG).show();
                // Read committed state again: all three checkmarks are derived from the two saved choices.
                render();
            });
        }
    }
    /** Short labels share a row; large text and narrow windows use full-width touch targets. */
    private static final class ChoiceRow extends LinearLayout {
        ChoiceRow(Context context){super(context);setOrientation(HORIZONTAL);}
        @Override protected void onMeasure(int widthSpec,int heightSpec){
            int width=View.MeasureSpec.getSize(widthSpec);
            boolean stacked=getResources().getConfiguration().fontScale>=1.3f||
                (width>0&&width<Settings.dp(getContext(),300));
            int direction=stacked?VERTICAL:HORIZONTAL;
            if(getOrientation()!=direction){
                setOrientation(direction);
                for(int i=0;i<getChildCount();i++)getChildAt(i).setLayoutParams(stacked?
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT):
                    new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
            }
            super.onMeasure(widthSpec,heightSpec);
        }
    }
    private static String tr(Context c,String en,String he){return Settings.label(c,en,he);}
}
