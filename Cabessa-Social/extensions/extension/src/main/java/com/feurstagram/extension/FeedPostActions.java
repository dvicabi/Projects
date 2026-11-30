package com.feurstagram.extension;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;

/** Local actions only on a proven main-feed delivery. The native options remain reachable. */
public final class FeedPostActions {
    private static WeakReference<Dialog> active=new WeakReference<>(null);
    private FeedPostActions(){}
    public static String nativeOwner(Object delegate){return null;}
    public static Object nativeSession(Object delegate){return null;}
    public static void nativeOptions(Object delegate,View view,Object media,Object row,int position){}
    private static boolean current(Activity a,Object delegate,Object session,String owner){
        if(!Activities.hasWindow(a)||session==null||owner==null)return false;
        try{return session==nativeSession(delegate)&&session==FollowingNative.session(a)
                &&owner.equals(nativeOwner(delegate))&&owner.equals(FollowingNative.owner(session));}
        catch(RuntimeException|LinkageError error){return false;}
    }
    public static boolean offer(Object delegate,View view,Object media,Object row,int position){
        if(view==null||!view.isAttachedToWindow()||Looper.myLooper()!=Looper.getMainLooper())return false;
        Dialog dialog=null;
        try{
            Activity a=Activities.forViewStrict(view);
            Object session=nativeSession(delegate);
            String owner=FeedMuteRules.id(nativeOwner(delegate));
            String author=FeedMuteRules.id(NativePostInfo.authorId(media));
            String name=FeedMuteRules.name(NativePostInfo.authorName(media));
            String key=FeedPostKey.of(NativePostInfo.mediaId(media),author);
            if(name==null||owner==null||owner.equals(author)||!current(a,delegate,session,owner)
                ||!FeedDeliveryLedger.matches(owner,key,author)||Block.isReelMedia(media))return false;
            Dialog old=active.get();if(old!=null&&old.isShowing())old.dismiss();
            FeedPostState.Snapshot state=FeedPostState.snapshot(a,owner);
            if(!state.valid)return false;
            boolean viewed=state.viewed.contains(key);
            boolean hidden=ScopedFeedMutes.hidden(a,owner).containsKey(author);
            final Dialog sheet=new Dialog(a);dialog=sheet;
            sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout content=new LinearLayout(a);content.setOrientation(LinearLayout.VERTICAL);
            content.setLayoutDirection(a.getResources().getConfiguration().getLayoutDirection());
            int pad=CabessaUi.dp(a,16);content.setPadding(pad,pad,pad,pad);
            content.setBackground(CabessaUi.rounded(a,CabessaUi.colors(a).surface,16));
            TextView title=new TextView(a);Settings.titleLarge(title);
            title.setText("@"+name);title.setTextDirection(View.TEXT_DIRECTION_LTR);content.addView(title);
            TextView subtitle=new TextView(a);Settings.body(subtitle);
            subtitle.setText(viewed?tr(a,"Marked as viewed locally","סומן כנצפה במכשיר"):tr(a,"Not marked as viewed","טרם סומן כנצפה"));content.addView(subtitle);
            Button mark=CabessaUi.secondaryButton(a,viewed?tr(a,"Mark as not viewed","סמן כלא נצפה"):tr(a,"Mark as viewed","סמן כנצפה"));add(content,mark);
            mark.setOnClickListener(v->{
                if(!valid(a,delegate,session,owner,media,key,author)){sheet.dismiss();return;}
                boolean saved=FeedPostState.mark(a,owner,key,!viewed);sheet.dismiss();notice(a,saved);
            });
            if(!hidden){
                Button hide=CabessaUi.secondaryButton(a,tr(a,"Hide this account from feed","הסתר את החשבון הזה מהפיד"));add(content,hide);
                hide.setOnClickListener(v->{
                    if(!valid(a,delegate,session,owner,media,key,author)){sheet.dismiss();return;}
                    boolean saved=ScopedFeedMutes.set(a,owner,author,name,true);sheet.dismiss();notice(a,saved);
                });
            }
            Button original=CabessaUi.primaryButton(a,tr(a,"Instagram options","אפשרויות אינסטגרם"));add(content,original);
            original.setOnClickListener(v->{
                sheet.dismiss();
                view.post(()->{
                    if(!view.isAttachedToWindow()||Activities.forViewStrict(view)!=a
                            ||!valid(a,delegate,session,owner,media,key,author))return;
                    try{nativeOptions(delegate,view,media,row,position);}
                    catch(RuntimeException|LinkageError error){Toast.makeText(a,tr(a,"Reopen the post options.","פתח מחדש את אפשרויות הפוסט."),Toast.LENGTH_SHORT).show();}
                });
            });
            Button cancel=CabessaUi.textButton(a,tr(a,"Cancel","ביטול"));add(content,cancel);
            cancel.setOnClickListener(v->sheet.dismiss());
            // Scroll container keeps all actions reachable with enlarged fonts.
            android.widget.ScrollView scroll=new android.widget.ScrollView(a);
            scroll.setFillViewport(false);scroll.addView(content);
            sheet.setContentView(scroll);sheet.setCanceledOnTouchOutside(true);sheet.show();
            Window window=sheet.getWindow();
            if(window!=null){
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                int width=Math.min(CabessaUi.dp(a,420),a.getResources().getDisplayMetrics().widthPixels-2*pad);
                window.setLayout(Math.max(CabessaUi.dp(a,200),width),ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            active=new WeakReference<>(sheet);return true;
        }catch(RuntimeException|LinkageError error){if(dialog!=null&&dialog.isShowing())dialog.dismiss();return false;}
    }
    private static boolean valid(Activity a,Object delegate,Object session,String owner,Object media,String key,String author){
        try{return current(a,delegate,session,owner)&&author.equals(NativePostInfo.authorId(media))
            &&key.equals(FeedPostKey.of(NativePostInfo.mediaId(media),author))&&FeedDeliveryLedger.matches(owner,key,author)
            &&!Block.isReelMedia(media);}
        catch(RuntimeException|LinkageError error){return false;}
    }
    private static void add(LinearLayout c,Button b){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin=CabessaUi.dp(c.getContext(),8);c.addView(b,p);
    }
    private static String tr(Activity a,String en,String he){return Settings.label(a,en,he);}
    private static void notice(Activity a,boolean saved){
        Toast.makeText(a,saved?tr(a,"Saved locally. Refresh the feed to apply.","נשמר במכשיר. רענן את הפיד כדי להחיל."):
            tr(a,"Could not save the selection.","לא ניתן לשמור את הבחירה."),Toast.LENGTH_SHORT).show();
    }
}
