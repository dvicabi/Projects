package com.feurstagram.extension;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.widget.ScrollView;
import android.widget.ListView;
import android.widget.BaseAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.text.TextUtils;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.InputType;
import android.widget.EditText;

import java.util.Collections;
import java.util.Locale;

/** Opaque foreground owner for one Reel. Back returns to the paused Story or Direct screen. */
public final class SingleReelActivity extends Activity implements TextureView.SurfaceTextureListener {
    static final String EXTRA_SOURCE = "com.feurstagram.extension.REEL_SOURCE";
    static final String EXTRA_HANDOFF = "com.feurstagram.extension.REEL_HANDOFF";
    static final String EXTRA_LOOKUP = "com.feurstagram.extension.REEL_LOOKUP";
    static final String EXTRA_AUTHOR = "com.feurstagram.extension.REEL_AUTHOR";
    static final String EXTRA_CODE = "com.feurstagram.extension.REEL_CODE";
    private String author,code;
    private ReelSocialController social;
    private boolean socialResumed;
    private TextView captionLabel,likeCountLabel,commentCountLabel,socialStatus;
    private ImageButton likeButton,commentButton,saveButton,moreButton;
    private Dialog commentsDialog,secondaryDialog;
    private ListView commentList;
    private CommentAdapter commentAdapter;
    private Button moreComments,laterComments,refreshComments,threadBack,threadReply,sendComment;
    private TextView commentsStatus,commentsTitle,threadText,replyLabel,composerStatus;
    private EditText commentDraft;
    private ImageButton cancelReply;
    private LinearLayout threadHeader;
    private boolean updatingDraft;
    private int pendingPlayerAction;
    private long pendingPlayerActionDeadline;
    private static final int SHARE_LINK=10,SHOW_CAPTION=11,SHOW_CREATOR=12,COPY_LINK=13;
    private boolean muted;
    private TextView creatorLabel;
    private ImageButton shareButton,muteButton;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AudioAttributes audioAttributes = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build();
    private SingleReelPlaybackState state;
    private SingleReelHandoff handoff;
    private String source;
    private MediaPlayer player;
    private Surface surface;
    private TextureView texture;
    private TextView status;
    private TextView elapsed;
    private Button playback;
    private SeekBar progress;
    private ProgressBar loading;
    private AudioManager audio;
    private AudioFocusRequest focusRequest;
    private boolean focusHeld;
    private boolean prepared;
    private boolean finished;
    private boolean failed;
    private boolean seeking;
    private boolean restoringPosition;
    private boolean lookupPending;
    private boolean lookupStarted;
    private long savedPosition;
    private int videoWidth;
    private int videoHeight;
    private final Runnable prepareTimeout = () -> fail(false);
    private final Runnable seekTimeout = () -> fail(false);

    @Override protected void onCreate(Bundle saved) {
        // This platform theme is opaque and non-floating. Never use a dialog or
        // translucent theme: the source Activity must reach onStop().
        setTheme(android.R.style.Theme_Material_NoActionBar);
        super.onCreate(saved);
        state = new SingleReelPlaybackState(saved == null);
        source = SingleReelSource.authorizedCdnUrl(getIntent().getStringExtra(EXTRA_SOURCE));
        author=source==null?null:ReelDetails.author(getIntent().getStringExtra(EXTRA_AUTHOR));
        code=source==null?null:ReelDetails.code(getIntent().getStringExtra(EXTRA_CODE));
        lookupPending = source == null && getIntent().getBooleanExtra(EXTRA_LOOKUP, false);
        if (saved != null) {
            savedPosition = Math.max(0, saved.getLong("position", 0));
            finished = saved.getBoolean("finished", false);
            muted=saved.getBoolean("muted",false);
        }
        Object retained=getLastNonConfigurationInstance();
        if(retained instanceof ReelSocialController){social=(ReelSocialController)retained;social.attach(this);}
        createContent();
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(audioAttributes).setOnAudioFocusChangeListener(change -> {
                    if (change < 0) {
                        state.pauseRequested();
                        pauseMedia();
                    }
                }, handler).build();
        SingleReelPlayer.created(this);
        handoff = SingleReelHandoff.find(getIntent().getLongExtra(EXTRA_HANDOFF, -1));
        if (handoff != null && handoff.validIdentity()) handoff.attach(this::onHandoffChanged);
        else expirePlaybackIdentity();
        if (source == null && !lookupPending) fail(false);
    }

    /** Native request completion updates this same opaque screen, never launches another one. */
    void presentSource(String candidate){presentSource(candidate,null,null);}
    void presentSource(String candidate,String creator,String shortcode){
        if (failed || isFinishing()) return;
        if (!ensurePlaybackIdentity()) return;
        lookupPending = false;
        source = SingleReelSource.authorizedCdnUrl(candidate);
        // A URL may survive same-process recreation only with its live handoff.
        // It never substitutes for account ownership after process restoration.
        author=source==null?null:ReelDetails.author(creator);
        code=source==null?null:ReelDetails.code(shortcode);
        getIntent().putExtra(EXTRA_AUTHOR,author);getIntent().putExtra(EXTRA_CODE,code);
        updateDetails();socialChanged();
        getIntent().putExtra(EXTRA_SOURCE, source);
        getIntent().putExtra(EXTRA_LOOKUP, false);
        if (source == null) fail(false);
        else prepareIfPossible();
    }

    private void createContent() {
        // One TextureView and no RecyclerView, pager, swipe routing or next source.
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);
        root.setLayoutDirection(getResources().getConfiguration().getLayoutDirection());
        root.setFitsSystemWindows(false);
        FrameLayout video=new FrameLayout(this);video.setBackgroundColor(Color.BLACK);
        root.addView(video,new FrameLayout.LayoutParams(-1,-1));
        texture=new TextureView(this);texture.setSurfaceTextureListener(this);
        texture.setContentDescription(text("סרטון בודד. לחיצה להשהיה או ניגון","Single video. Tap to pause or play"));
        texture.setOnClickListener(v->toggle());
        video.addView(texture,new FrameLayout.LayoutParams(-1,-1));
        FrameLayout chrome=new FrameLayout(this);root.addView(chrome,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12),dp(4),dp(12),dp(4));
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xbb000000,0x00000000}));
        ImageButton close=CabessaUi.iconButton(this,CabessaUi.Icon.CLOSE,text("חזרה","Back"),true);
        close.setOnClickListener(v->finish());top.addView(close,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView heading=label("Reels",20);heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        heading.setShadowLayer(dp(2),0,dp(1),Color.BLACK);top.addView(heading,new LinearLayout.LayoutParams(0,dp(48),1));
        chrome.addView(top,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));
        loading=new ProgressBar(this);loading.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        chrome.addView(loading,new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER));
        status=label(text("טוען את הסרטון…","Loading video…"),15);
        status.setGravity(Gravity.CENTER);status.setPadding(dp(20),dp(12),dp(20),dp(12));
        status.setShadowLayer(dp(3),0,dp(1),Color.BLACK);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        FrameLayout.LayoutParams st=new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER);st.topMargin=dp(80);chrome.addView(status,st);

        // Native-style bottom scrim with metadata and a vertical action rail.
        LinearLayout bottom=new LinearLayout(this);bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(14),dp(24),dp(10),dp(0));
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,new int[]{0xee000000,0x00000000}));
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.BOTTOM);body.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        LinearLayout metadata=new LinearLayout(this);metadata.setOrientation(LinearLayout.VERTICAL);
        metadata.setLayoutDirection(getResources().getConfiguration().getLayoutDirection());
        metadata.setPadding(dp(2),0,dp(10),dp(8));
        creatorLabel=label("",15);creatorLabel.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        creatorLabel.setTextDirection(View.TEXT_DIRECTION_LTR);creatorLabel.setSingleLine(true);creatorLabel.setEllipsize(TextUtils.TruncateAt.END);
        creatorLabel.setShadowLayer(dp(2),0,dp(1),Color.BLACK);metadata.addView(creatorLabel);
        creatorLabel.setMinHeight(dp(48));creatorLabel.setGravity(Gravity.CENTER_VERTICAL);
        creatorLabel.setContentDescription(text("פרטי היוצר","Creator details"));creatorLabel.setOnClickListener(v->showCreator());
        captionLabel=label("",14);captionLabel.setGravity(Gravity.START);captionLabel.setMaxLines(3);
        captionLabel.setEllipsize(TextUtils.TruncateAt.END);captionLabel.setShadowLayer(dp(2),0,dp(1),Color.BLACK);
        captionLabel.setOnClickListener(v->showCaption());metadata.addView(captionLabel);
        socialStatus=label("",12);socialStatus.setTextColor(0xffdedede);socialStatus.setMaxLines(3);
        socialStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);metadata.addView(socialStatus);
        LinearLayout timeRow=new LinearLayout(this);timeRow.setGravity(Gravity.CENTER_VERTICAL);
        playback=CabessaUi.button(this,text("ניגון","Play"),0x66000000,Color.WHITE,CabessaUi.DARK,true);
        playback.setEnabled(false);playback.setOnClickListener(v->toggle());
        timeRow.addView(playback,new LinearLayout.LayoutParams(-2,-2));
        elapsed=label("0:00 / 0:00",12);elapsed.setTextDirection(View.TEXT_DIRECTION_LTR);elapsed.setGravity(Gravity.CENTER);
        elapsed.setShadowLayer(dp(2),0,dp(1),Color.BLACK);timeRow.addView(elapsed,new LinearLayout.LayoutParams(0,dp(48),1));
        metadata.addView(timeRow);body.addView(metadata,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout rail=new LinearLayout(this);rail.setOrientation(LinearLayout.VERTICAL);rail.setGravity(Gravity.CENTER_HORIZONTAL);
        likeButton=railButton(rail,CabessaUi.Icon.HEART,text("לייק","Like"),v->{if(social!=null)social.like();});
        likeCountLabel=railLabel(rail);
        commentButton=railButton(rail,CabessaUi.Icon.COMMENT,text("תגובות","Comments"),v->showComments());
        commentCountLabel=railLabel(rail);
        shareButton=railButton(rail,CabessaUi.Icon.SEND,text("שיתוף באינסטגרם","Share in Instagram"),v->queuePlayerAction(ReelNativeRoutes.DIRECT));
        saveButton=railButton(rail,CabessaUi.Icon.BOOKMARK,text("שמירה","Save"),v->{if(social!=null)social.save();});
        muteButton=railButton(rail,CabessaUi.Icon.SOUND_ON,text("השתקה","Mute"),v->{
            if(!prepared||player==null||failed)return;
            muted=!muted;applyVolume();updateMute();
        });
        moreButton=railButton(rail,CabessaUi.Icon.MORE,text("אפשרויות נוספות","More options"),v->showMore());
        // When landscape height is limited the rail may scroll its buttons, never videos.
        ScrollView railScroll=new ScrollView(this);railScroll.setVerticalScrollBarEnabled(false);
        railScroll.setFillViewport(false);railScroll.addView(rail,new ScrollView.LayoutParams(-1,-2));
        int availableDp=getResources().getConfiguration().screenHeightDp;
        int railHeight=Math.max(96,Math.min(360,availableDp-145));
        body.addView(railScroll,new LinearLayout.LayoutParams(dp(64),dp(railHeight)));
        bottom.addView(body);
        progress = new SeekBar(this);
        // Media time advances left-to-right even when the surrounding controls
        // follow a Hebrew per-app locale.
        progress.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        progress.setMax(1000);
        progress.setEnabled(false);
        progress.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        progress.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(0xff363636));
        progress.setContentDescription(text("מיקום בסרטון", "Position in video"));
        progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { seeking = true; }
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser && prepared && player != null) {
                    try { elapsed.setText(time(player.getDuration() * (long) value / 1000) + " / " + time(player.getDuration())); }
                    catch (IllegalStateException ignored) { fail(false); }
                }
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (!prepared || player == null) return;
                try {
                    seekPosition(player.getDuration() * (long) bar.getProgress() / 1000);
                    if (finished) {
                        finished = false;
                        state.pauseRequested();
                        status.setVisibility(View.GONE);
                        playback.setText(text("ניגון", "Play"));
                    }
                } catch (IllegalStateException ignored) { fail(false); }
            }
        });

        bottom.addView(progress,new LinearLayout.LayoutParams(-1,dp(40)));
        chrome.addView(bottom,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        setContentView(root);
        Window window=getWindow();window.setStatusBarColor(Color.TRANSPARENT);window.setNavigationBarColor(Color.BLACK);
        window.setBackgroundDrawableResource(android.R.color.black);
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R){window.setDecorFitsSystemWindows(false);window.getDecorView().setSystemUiVisibility(0);}
        else window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        Settings.applyWindowInsets(chrome,(left,t,right,b)->chrome.setPadding(left,t,right,b));
        updateDetails();updateMute();socialChanged();
        if(Config.isGrayscale())Grayscale.apply(root);
    }
    private ImageButton railButton(LinearLayout rail,CabessaUi.Icon icon,String description,View.OnClickListener click){
        ImageButton button=CabessaUi.iconButton(this,icon,description,true);
        button.setPadding(dp(9),dp(9),dp(9),dp(9));button.setOnClickListener(click);
        button.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                CabessaUi.rounded(this,0x22000000,24),CabessaUi.rounded(this,Color.WHITE,24)));
        rail.addView(button,new LinearLayout.LayoutParams(dp(54),dp(48)));return button;
    }
    private TextView railLabel(LinearLayout rail){
        TextView label=label("",11);label.setGravity(Gravity.CENTER);label.setTextDirection(View.TEXT_DIRECTION_LTR);
        label.setShadowLayer(dp(2),0,dp(1),Color.BLACK);rail.addView(label,new LinearLayout.LayoutParams(-1,-2));return label;
    }
    void bindSocial(ReelSocialController controller){
        if(social!=null)social.detach(false);
        social=controller;if(social!=null)social.attach(this);socialChanged();
    }
    boolean socialForeground(){return socialResumed&&!failed&&!isFinishing()&&!isDestroyed()&&state!=null
            &&state.hasStoppedSource()&&handoff!=null&&handoff.validIdentity();}
    Activity socialOrigin(){return handoff==null?null:handoff.originActivity();}
    boolean socialActionFocus(boolean inComments){
        if(!socialForeground())return false;
        if(!inComments)return hasWindowFocus()&&(commentsDialog==null||!commentsDialog.isShowing())
                &&(secondaryDialog==null||!secondaryDialog.isShowing());
        return commentsDialog!=null&&commentsDialog.isShowing()&&commentsDialog.getWindow()!=null
                &&commentsDialog.getWindow().getDecorView().hasWindowFocus();
    }
    void socialChanged(){
        if(likeButton==null)return;
        boolean available=social!=null&&social.current();
        boolean busy=available&&social.state.busy();
        Boolean liked=available?social.state.liked():null,saved=available?social.state.saved():null;
        likeButton.setVisibility(liked==null?View.GONE:View.VISIBLE);
        saveButton.setVisibility(saved==null?View.GONE:View.VISIBLE);
        commentButton.setVisibility(available?View.VISIBLE:View.GONE);
        shareButton.setVisibility(social!=null&&social.routeAvailable(ReelNativeRoutes.DIRECT)?View.VISIBLE:View.GONE);
        shareButton.setEnabled(available&&!busy);creatorLabel.setEnabled(available);
        likeButton.setEnabled(available&&!busy);saveButton.setEnabled(available&&!busy);commentButton.setEnabled(available&&!busy);
        CabessaUi.setIcon(likeButton,Boolean.TRUE.equals(liked)?CabessaUi.Icon.HEART_FILLED:CabessaUi.Icon.HEART,true);
        if(Boolean.TRUE.equals(liked))likeButton.setImageTintList(ColorStateList.valueOf(0xffff3040));
        CabessaUi.setIcon(saveButton,Boolean.TRUE.equals(saved)?CabessaUi.Icon.BOOKMARK_FILLED:CabessaUi.Icon.BOOKMARK,true);
        likeButton.setContentDescription(Boolean.TRUE.equals(liked)?text("ביטול לייק","Unlike"):text("לייק","Like"));
        saveButton.setContentDescription(Boolean.TRUE.equals(saved)?text("הסרת שמירה","Remove save"):text("שמירה","Save"));
        Integer likes=available?social.state.likes():null,comments=available?social.commentCount:null;
        likeCountLabel.setText(likes==null?"":Integer.toString(likes));likeCountLabel.setVisibility(likes==null?View.GONE:View.VISIBLE);
        commentCountLabel.setText(comments==null?"":Integer.toString(comments));commentCountLabel.setVisibility(comments==null?View.GONE:View.VISIBLE);
        String caption=social==null?"":social.caption;captionLabel.setText(caption);captionLabel.setVisibility(caption.isEmpty()?View.GONE:View.VISIBLE);
        String error=social==null?null:social.error();
        socialStatus.setText(social!=null&&social.composer.uncertain()?text("שליחת התגובה לא אושרה. פתח תגובות ורענן.","Comment not confirmed. Open comments and refresh."):
            social!=null&&social.commentLikeUncertain()?text("מצב לייק לתגובה לא אושר. פתח תגובות ורענן.","A comment like is unconfirmed. Open comments and refresh."):
            social!=null&&social.mutationUncertain()?text("לא התקבל אישור לפעולה. פתח את הסרטון מחדש.","Action not confirmed. Reopen the video."):
            busy?text("מעדכן…","Updating…"):"not_sent".equals(error)?text("לא ניתן היה לשלוח את הפעולה.","The action could not be sent."):"");
        socialStatus.setVisibility(socialStatus.length()==0?View.GONE:View.VISIBLE);
        updateCommentSheet();
    }
    private void showCaption(){
        if(social==null||!social.current()||social.caption.isEmpty()||!socialActionFocus(false))return;
        state.pauseRequested();pauseMedia();
        showSecondaryDialog(new android.app.AlertDialog.Builder(this).setTitle(author==null?text("תיאור","Caption"):"@"+author)
            .setMessage(social.caption).setPositiveButton(text("סיום","Done"),null).create());
    }
    private void showMore(){
        if(!socialActionFocus(false))return;
        state.pauseRequested();pauseMedia();
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();java.util.ArrayList<Runnable> actions=new java.util.ArrayList<>();
        if(ReelDetails.shareUrl(code)!=null&&source!=null&&!failed){
            labels.add(text("שתף קישור באפליקציה אחרת","Share link in another app"));actions.add(()->queuePlayerAction(SHARE_LINK));
            labels.add(text("העתק קישור","Copy link"));actions.add(()->queuePlayerAction(COPY_LINK));
        }
        if(social!=null&&social.current()){
            labels.add(text("פרטי היוצר","Creator details"));actions.add(()->queuePlayerAction(SHOW_CREATOR));
            if(!social.caption.isEmpty()){labels.add(text("תיאור מלא","Full caption"));actions.add(()->queuePlayerAction(SHOW_CAPTION));}
            if(social.routeAvailable(ReelNativeRoutes.REPORT)){labels.add(text("דיווח על הסרטון","Report this video"));actions.add(()->queuePlayerAction(ReelNativeRoutes.REPORT));}
        }
        labels.add(text("סגירה וחזרה","Close and return"));actions.add(this::finish);
        showSecondaryDialog(new android.app.AlertDialog.Builder(this).setItems(labels.toArray(new String[0]),(d,which)->{
            // An old dialog callback cannot act after dismissal, backgrounding
            // or replacement by a newer menu, even if the player has resumed.
            if(secondaryDialog!=d||!secondaryDialog.isShowing()||!socialForeground())return;
            Window window=secondaryDialog.getWindow();
            if(window==null||!window.getDecorView().hasWindowFocus())return;
            actions.get(which).run();
        }).setNegativeButton(text("ביטול","Cancel"),null).create());
    }
    private void showSecondaryDialog(android.app.AlertDialog dialog){
        if(!socialActionFocus(false))return;
        secondaryDialog=dialog;
        dialog.setOnDismissListener(d->{if(secondaryDialog==dialog)secondaryDialog=null;});
        dialog.show();
    }
    private void dismissSecondaryDialog(){
        Dialog dialog=secondaryDialog;secondaryDialog=null;
        if(dialog!=null)dialog.dismiss();
    }
    /** A menu click is not a focused player window. Wait for the actual focus event. */
    private void queuePlayerAction(int action){
        if(!socialForeground())return;
        state.pauseRequested();pauseMedia();
        pendingPlayerAction=action;pendingPlayerActionDeadline=android.os.SystemClock.elapsedRealtime()+2000L;
        handler.post(this::consumePlayerAction);
        handler.postDelayed(this::consumePlayerAction,2100L);
    }
    private void consumePlayerAction(){
        if(pendingPlayerAction==0)return;
        if(!socialForeground()||android.os.SystemClock.elapsedRealtime()>pendingPlayerActionDeadline){pendingPlayerAction=0;return;}
        if(!socialActionFocus(false))return;
        int action=pendingPlayerAction;pendingPlayerAction=0;
        if(action==SHARE_LINK){share();return;}
        if(action==COPY_LINK){copyLink();return;}
        if(action==SHOW_CAPTION){showCaption();return;}
        if(action==SHOW_CREATOR){showCreator();return;}
        if(social==null||!social.launchRoute(action))Toast.makeText(this,text("לא ניתן לפתוח את האפשרות כרגע.","This option is unavailable right now."),Toast.LENGTH_SHORT).show();
    }
    private void showCreator(){
        if(social==null||!social.current()||!socialActionFocus(false))return;
        state.pauseRequested();pauseMedia();
        String name=social.creatorName(),bio=social.creatorBio();
        StringBuilder details=new StringBuilder();
        if(name!=null&&!name.trim().isEmpty())details.append(name.length()>200?name.substring(0,200):name).append('\n');
        if(author!=null)details.append('@').append(author).append('\n');
        if(bio!=null&&!bio.trim().isEmpty())details.append('\n').append(bio.length()>4000?bio.substring(0,4000):bio);
        if(details.length()==0)details.append(text("אין פרטים זמינים כרגע.","No details are available right now."));
        showSecondaryDialog(new android.app.AlertDialog.Builder(this).setTitle(text("פרטי היוצר","Creator details"))
            .setMessage(details.toString()).setPositiveButton(text("סיום","Done"),null).create());
    }
    private void copyLink(){
        String link=ReelDetails.shareUrl(code);
        if(link==null||source==null||failed||!socialActionFocus(false))return;
        android.content.ClipboardManager clip=(android.content.ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
        if(clip!=null)clip.setPrimaryClip(android.content.ClipData.newPlainText("Instagram",link));
    }
    private void showComments(){
        if(social==null||!social.current()||!socialActionFocus(false))return;
        state.pauseRequested();pauseMedia();
        if(commentsDialog!=null&&commentsDialog.isShowing())return;
        Dialog dialog=new Dialog(this);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet=new LinearLayout(this);sheet.setOrientation(LinearLayout.VERTICAL);sheet.setPadding(dp(16),dp(4),dp(16),dp(8));
        sheet.setLayoutDirection(getResources().getConfiguration().getLayoutDirection());
        sheet.setBackground(CabessaUi.rounded(this,CabessaUi.DARK.surface,16));
        // Headers and pagination scroll with the list, leaving the composer usable
        // when the keyboard or a large font reduces the available height.
        LinearLayout header=new LinearLayout(this);header.setOrientation(LinearLayout.VERTICAL);
        LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton close=CabessaUi.iconButton(this,CabessaUi.Icon.CLOSE,text("סגירת תגובות","Close comments"),true);
        close.setOnClickListener(v->dialog.dismiss());heading.addView(close,new LinearLayout.LayoutParams(dp(48),dp(48)));
        commentsTitle=label(text("תגובות","Comments"),18);commentsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        heading.addView(commentsTitle,new LinearLayout.LayoutParams(0,-2,1));
        refreshComments=commentTextButton(text("רענון","Refresh"));refreshComments.setOnClickListener(v->{if(social!=null)social.refreshComments();});heading.addView(refreshComments);
        header.addView(heading);
        commentsStatus=label("",13);commentsStatus.setTextColor(CabessaUi.DARK.secondary);
        commentsStatus.setPadding(0,0,0,dp(8));commentsStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);header.addView(commentsStatus);
        threadHeader=new LinearLayout(this);threadHeader.setOrientation(LinearLayout.VERTICAL);
        threadBack=commentTextButton(text("חזרה לתגובות","Back to comments"));threadBack.setOnClickListener(v->{if(social!=null)social.closeReplies();});threadHeader.addView(threadBack);
        threadText=label("",14);threadText.setMaxLines(3);threadText.setEllipsize(TextUtils.TruncateAt.END);threadHeader.addView(threadText);
        threadReply=commentTextButton(text("השב לתגובה","Reply to comment"));
        threadReply.setOnClickListener(v->{if(social!=null&&social.thread()!=null){social.replyTo(social.thread());focusComposer();}});threadHeader.addView(threadReply);header.addView(threadHeader);
        commentList=new ListView(this);commentList.setDivider(null);commentList.setCacheColorHint(Color.TRANSPARENT);
        commentList.addHeaderView(header,null,false);
        LinearLayout paging=new LinearLayout(this);paging.setGravity(Gravity.CENTER_VERTICAL);
        moreComments=commentTextButton(text("טען תגובות","Load comments"));moreComments.setOnClickListener(v->{if(social!=null)social.loadComments(false);});
        laterComments=commentTextButton(text("תשובות מאוחרות יותר","Later replies"));laterComments.setOnClickListener(v->{if(social!=null)social.loadComments(true);});
        paging.addView(moreComments,new LinearLayout.LayoutParams(0,-2,1));paging.addView(laterComments,new LinearLayout.LayoutParams(0,-2,1));
        commentList.addFooterView(paging,null,false);
        commentAdapter=new CommentAdapter();commentList.setAdapter(commentAdapter);
        sheet.addView(commentList,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout replyRow=new LinearLayout(this);replyRow.setGravity(Gravity.CENTER_VERTICAL);
        replyLabel=label("",12);replyLabel.setTextColor(CabessaUi.DARK.secondary);replyLabel.setSingleLine(true);replyLabel.setEllipsize(TextUtils.TruncateAt.END);
        replyRow.addView(replyLabel,new LinearLayout.LayoutParams(0,dp(28),1));
        cancelReply=CabessaUi.iconButton(this,CabessaUi.Icon.CLOSE,text("ביטול תשובה וחזרה לתגובה לסרטון","Cancel reply and comment on the video"),true);
        cancelReply.setOnClickListener(v->{if(social!=null)social.cancelReply();});replyRow.addView(cancelReply,new LinearLayout.LayoutParams(dp(48),dp(48)));sheet.addView(replyRow);
        LinearLayout composing=new LinearLayout(this);composing.setGravity(Gravity.BOTTOM);
        commentDraft=new EditText(this);commentDraft.setTextSize(14);commentDraft.setTextColor(CabessaUi.DARK.text);commentDraft.setHintTextColor(CabessaUi.DARK.secondary);
        commentDraft.setHint(text("הוסף תגובה…","Add a comment…"));commentDraft.setGravity(Gravity.TOP|Gravity.START);
        commentDraft.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        commentDraft.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        commentDraft.setMaxLines(getResources().getConfiguration().screenHeightDp<480?1:3);commentDraft.setMinHeight(dp(48));
        commentDraft.setPadding(dp(12),dp(10),dp(12),dp(10));commentDraft.setBackground(CabessaUi.rounded(this,CabessaUi.DARK.raised,24));
        commentDraft.setContentDescription(text("טקסט התגובה","Comment text"));
        composing.addView(commentDraft,new LinearLayout.LayoutParams(0,-2,1));
        sendComment=commentTextButton(text("שלח","Post"));sendComment.setOnClickListener(v->{if(social!=null)social.submitComment();});composing.addView(sendComment);
        sheet.addView(composing);
        composerStatus=label("",12);composerStatus.setTextColor(CabessaUi.DARK.secondary);composerStatus.setPadding(dp(4),dp(4),dp(4),0);sheet.addView(composerStatus);
        commentDraft.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){}
            @Override public void afterTextChanged(Editable value){if(!updatingDraft&&social!=null){social.draft(value.toString());updateComposer();}}
        });
        dialog.setContentView(sheet);commentsDialog=dialog;
        dialog.setOnDismissListener(d->{
            commentsDialog=null;commentList=null;commentAdapter=null;commentsStatus=null;commentsTitle=null;moreComments=null;laterComments=null;
            refreshComments=null;threadBack=null;threadReply=null;threadText=null;threadHeader=null;
            commentDraft=null;sendComment=null;replyLabel=null;cancelReply=null;composerStatus=null;if(social!=null)social.pause();
        });
        dialog.show();
        Window win=dialog.getWindow();if(win!=null){win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));win.setGravity(Gravity.BOTTOM);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            win.setLayout(-1,getResources().getConfiguration().screenHeightDp<480?-1:(int)(getResources().getDisplayMetrics().heightPixels*.82f));}
        updateCommentSheet();
        // Wait until the sheet actually has window focus, not a timing guess.
        // A manual Load action remains available if focus is not granted.
        android.view.ViewTreeObserver observer=sheet.getViewTreeObserver();
        android.view.ViewTreeObserver.OnWindowFocusChangeListener onFocus=new android.view.ViewTreeObserver.OnWindowFocusChangeListener(){
            @Override public void onWindowFocusChanged(boolean focused){
                if(!focused)return;
                if(sheet.getViewTreeObserver().isAlive())sheet.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
                if(commentsDialog==dialog&&social!=null&&!social.commentsLoaded()&&!social.state.busy())social.comments();
            }
        };
        if(observer.isAlive())observer.addOnWindowFocusChangeListener(onFocus);
        if(socialActionFocus(true)&&!social.commentsLoaded())social.comments();
    }
    private Button commentTextButton(String title){return CabessaUi.button(this,title,Color.TRANSPARENT,0xff8091ff,CabessaUi.DARK,false);}
    private void updateCommentSheet(){
        if(commentsDialog==null||commentAdapter==null||social==null)return;
        commentAdapter.replace(social.visibleComments());
        boolean busy=social.state.busy(),inThread=social.thread()!=null;
        boolean more=social.canLoadComments(false),later=social.canLoadComments(true);
        commentsTitle.setText(text(inThread?"תשובות":"תגובות",inThread?"Replies":"Comments"));
        commentsStatus.setText(social.composer.uncertain()?text("לא התקבל אישור לשליחה. אפשר לרענן כדי לבדוק; שליחה חוזרת חסומה.","Posting is unconfirmed. Refresh to check; another send is blocked."):
            busy?text(social.composer.busy()?"שולח תגובה…":"מעדכן…",social.composer.busy()?"Posting comment…":"Updating…"):
            "comments_failed".equals(social.error())?text("לא ניתן לטעון תגובות. אפשר לנסות שוב.","Unable to load comments. You can retry."):
            social.commentLikeUncertain()?text("מצב לייק לתגובה לא אושר. רענן כדי לבדוק.","A comment like is unconfirmed. Refresh to check."):
            "not_sent".equals(social.error())?text("הפעולה לא נשלחה. אפשר לנסות שוב.","The action was not sent. You can retry."):
            "thread_limit".equals(social.error())||social.commentsLimited()?text("הגענו למגבלת התצוגה. רענון יטען את התגובות מחדש.","Display limit reached. Refresh to load comments again."):
            social.commentsLoaded()&&!more&&!later?text("הסתיימה טעינת עמודי תגובות הטקסט","Returned text comment pages loaded"):
            text("תגובות טקסט לסרטון זה בלבד","Text comments for this video only"));
        refreshComments.setEnabled(!busy&&social.current());
        moreComments.setText(text(inThread?"תשובות קודמות":social.commentsLoaded()?"טען עוד תגובות":"טען תגובות",inThread?"Earlier replies":social.commentsLoaded()?"Load more comments":"Load comments"));
        moreComments.setVisibility(more?View.VISIBLE:View.GONE);laterComments.setVisibility(later?View.VISIBLE:View.GONE);
        moreComments.setEnabled(!busy);laterComments.setEnabled(!busy);
        threadHeader.setVisibility(inThread?View.VISIBLE:View.GONE);threadBack.setEnabled(!busy);threadReply.setEnabled(!busy&&!social.composer.uncertain());
        ReelCommentIndex.Record parent=inThread?social.commentIndex.get(social.thread()):null;
        threadText.setText(parent==null?"":"@"+parent.author+"\n"+parent.text);
        updateComposer();
    }
    private void updateComposer(){
        if(commentDraft==null||social==null)return;
        boolean locked=social.composer.busy()||social.composer.uncertain();
        String draft=social.composer.text();
        if(!commentDraft.getText().toString().equals(draft)){
            updatingDraft=true;commentDraft.setText(draft);commentDraft.setSelection(draft.length());updatingDraft=false;
        }
        commentDraft.setEnabled(!locked&&social.current());sendComment.setEnabled(social.canSubmit());
        ReelCommentIndex.Record target=social.replyTarget();boolean replying=social.composer.parentId()!=null;
        replyLabel.setText(replying?(target==null?text("תשובה לתגובה","Reply to comment"):text("תשובה ל־@","Reply to @")+target.author):text("תגובה לסרטון","Comment on this video"));
        cancelReply.setVisibility(replying?View.VISIBLE:View.GONE);cancelReply.setEnabled(!locked&&!social.state.busy());
        int points=draft.codePointCount(0,draft.length());
        composerStatus.setText(locked?text(social.composer.uncertain()?"הטיוטה נשמרת עד לאימות השליחה.":"ממתין לאישור…",social.composer.uncertain()?"Draft retained while posting is unconfirmed.":"Waiting for confirmation…"):
            !draft.isEmpty()&&!ReelCommentComposer.validText(draft)?text("יש להזין טקסט תקין, עד 2,200 תווים.","Enter valid text, up to 2,200 characters."):
            replying&&target==null?text("יש לטעון שוב את תגובת המקור לפני השליחה.","Reload the original comment before posting."):
            points==0?"":points+" / "+ReelCommentComposer.MAX_CODE_POINTS);
        composerStatus.setVisibility(composerStatus.length()==0?View.GONE:View.VISIBLE);
    }
    private void focusComposer(){
        if(commentDraft==null||!commentDraft.isEnabled())return;
        commentDraft.requestFocus();
        android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE);
        if(ime!=null)ime.showSoftInput(commentDraft,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
    }
    private final class CommentAdapter extends BaseAdapter{
        private java.util.List<ReelCommentIndex.Record> items=java.util.Collections.emptyList();
        void replace(java.util.List<ReelCommentIndex.Record> replacement){
            items=replacement;notifyDataSetChanged();
        }
        @Override public int getCount(){return items.size();}
        @Override public Object getItem(int position){return items.get(position);}
        @Override public long getItemId(int position){return position;}
        @Override public boolean isEnabled(int position){return false;}
        @Override public View getView(int position,View recycled,ViewGroup parent){
            CommentRow holder=recycled!=null&&recycled.getTag() instanceof CommentRow?(CommentRow)recycled.getTag():new CommentRow();
            ReelCommentIndex.Record item=items.get(position);final String id=item.id;
            boolean enabled=social!=null&&social.current()&&!social.state.busy();
            holder.user.setText("@"+item.author);holder.body.setText(item.text);
            CabessaUi.setIcon(holder.like,Boolean.TRUE.equals(item.liked)?CabessaUi.Icon.HEART_FILLED:CabessaUi.Icon.HEART,true);
            if(Boolean.TRUE.equals(item.liked))holder.like.setImageTintList(ColorStateList.valueOf(0xffff3040));
            holder.like.setContentDescription(text(Boolean.TRUE.equals(item.liked)?"ביטול לייק לתגובה של @":"לייק לתגובה של @",Boolean.TRUE.equals(item.liked)?"Unlike comment by @":"Like comment by @")+item.author);
            holder.like.setVisibility(item.liked==null?View.GONE:View.VISIBLE);holder.like.setEnabled(enabled);
            holder.like.setOnClickListener(v->{if(social!=null)social.likeComment(id);});
            holder.count.setText(item.likes==null?"":Integer.toString(item.likes));holder.count.setVisibility(item.likes==null?View.GONE:View.VISIBLE);
            holder.reply.setVisibility(item.parentId==null?View.VISIBLE:View.GONE);holder.reply.setEnabled(enabled&&!social.composer.uncertain());
            holder.reply.setOnClickListener(v->{if(social!=null){social.replyTo(id);focusComposer();}});
            holder.replies.setText(text("הצג תשובות","View replies")+(item.replies==null?"":" ("+item.replies+")"));
            holder.replies.setVisibility(item.parentId==null&&(item.replies==null||item.replies>0)?View.VISIBLE:View.GONE);holder.replies.setEnabled(enabled);
            holder.replies.setOnClickListener(v->{if(social!=null)social.openReplies(id);});
            return holder.row;
        }
    }
    private final class CommentRow{
        final LinearLayout row,actions;final TextView user,body,count;final ImageButton like;final Button reply,replies;
        CommentRow(){
            row=new LinearLayout(SingleReelActivity.this);row.setGravity(Gravity.TOP);row.setPadding(0,dp(10),0,dp(4));row.setTag(this);
            LinearLayout content=new LinearLayout(SingleReelActivity.this);content.setOrientation(LinearLayout.VERTICAL);
            user=label("",14);user.setTextDirection(View.TEXT_DIRECTION_LTR);user.setTypeface(Typeface.DEFAULT_BOLD);content.addView(user);
            body=label("",14);body.setTextIsSelectable(true);body.setPadding(0,dp(4),0,0);content.addView(body);
            actions=new LinearLayout(SingleReelActivity.this);reply=commentTextButton(text("השב","Reply"));replies=commentTextButton(text("הצג תשובות","View replies"));
            reply.setTextSize(12);replies.setTextSize(12);
            actions.addView(reply,new LinearLayout.LayoutParams(0,-2,.35f));actions.addView(replies,new LinearLayout.LayoutParams(0,-2,.65f));content.addView(actions);
            row.addView(content,new LinearLayout.LayoutParams(0,-2,1));
            LinearLayout reaction=new LinearLayout(SingleReelActivity.this);reaction.setOrientation(LinearLayout.VERTICAL);
            like=CabessaUi.iconButton(SingleReelActivity.this,CabessaUi.Icon.HEART,text("לייק לתגובה","Like comment"),true);reaction.addView(like,new LinearLayout.LayoutParams(dp(48),dp(48)));
            count=label("",11);count.setGravity(Gravity.CENTER);reaction.addView(count);row.addView(reaction);
        }
    }
    @Override public Object onRetainNonConfigurationInstance(){return social;}

    private void onHandoffChanged() {
        if (handoff != null && handoff.hasTimedOut()) {
            expirePlaybackIdentity();
            status.setText(text("הסטורי הקודם עדיין לא נעצר. חזור ונסה לפתוח את הסרטון שוב.",
                    "The previous Story has not stopped. Go back and open the video again."));
            return;
        }
        if (!ensurePlaybackIdentity()) return;
        if (handoff.isStopped()) {
            state.sourceStopped();
            prepareIfPossible();socialChanged();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (!ensurePlaybackIdentity()) return;
        state.resume();socialResumed=true;socialChanged();
        // Activity recreation may preserve an already-focused Window without
        // delivering another onWindowFocusChanged(true) to this new instance.
        // Reconcile the real Window state; this never requests autoplay.
        state.windowFocus(hasWindowFocus());
        prepareIfPossible();
        maybeStart();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (state == null) return;
        state.windowFocus(hasFocus);
        if (hasFocus) {
            consumePlayerAction();
            prepareIfPossible();
            maybeStart();
        } else pauseMedia();
    }

    @Override protected void onPause() {
        pendingPlayerAction=0;
        socialResumed=false;
        dismissSecondaryDialog();
        if(commentsDialog!=null)commentsDialog.dismiss();
        if(social!=null)social.pause();
        state.pause();
        SharedReelLoader.cancel(this);
        if (lookupPending) {
            if (handoff != null) handoff.discardSelection();
            fail(false);
        }
        pauseMedia();
        super.onPause();
    }

    @Override protected void onStop() {
        rememberPosition();
        releaseMedia();
        super.onStop();
    }

    @Override protected void onDestroy() {
        pendingPlayerAction=0;
        dismissSecondaryDialog();
        ReelNativeRoutes.closeFor(this);
        if(social!=null)social.detach(isChangingConfigurations());
        state.close();
        releaseMedia();
        if (handoff != null) {
            handoff.detach();
            if (!isChangingConfigurations()) handoff.close();
        }
        SingleReelPlayer.destroyed(this);
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle saved) {
        rememberPosition();
        saved.putLong("position", savedPosition);
        saved.putBoolean("finished", finished);
        saved.putBoolean("muted",muted);
        super.onSaveInstanceState(saved);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        state.windowFocus(hasWindowFocus());
        prepareIfPossible();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { fitVideo(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        rememberPosition();
        releaseMedia();
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}

    private void prepareIfPossible() {
        if (!state.canPrepare()) return;
        if (!ensurePlaybackIdentity()) return;
        if (lookupPending && !lookupStarted) {
            SingleReelHandoff.Selection selection = handoff == null ? null : handoff.takeSelection();
            lookupStarted = true;
            if (selection == null) fail(false);
            else SharedReelLoader.loadInPlayer(this, selection.session, selection.mediaId);
            return;
        }
        if (player != null || source == null || !texture.isAvailable()) return;
        try {
            surface = new Surface(texture.getSurfaceTexture());
            MediaPlayer created = new MediaPlayer();
            player = created;
            loading.setVisibility(View.VISIBLE);
            playback.setEnabled(false);
            created.setAudioAttributes(audioAttributes);
            created.setSurface(surface);
            created.setLooping(false);
            created.setOnPreparedListener(mp -> {
                if (failed || player != mp) return;
                if (!ensurePlaybackIdentity()) return;
                handler.removeCallbacks(prepareTimeout);
                prepared = true;
                state.prepared();
                applyVolume();if(failed)return;updateMute();
                loading.setVisibility(View.GONE);
                status.setVisibility(finished ? View.VISIBLE : View.GONE);
                if (finished) status.setText(text("הסרטון הסתיים", "Video finished"));
                playback.setText(text(finished ? "ניגון חוזר" : "ניגון", finished ? "Replay" : "Play"));
                playback.setEnabled(true);
                progress.setEnabled(mp.getDuration() > 0);
                videoWidth = mp.getVideoWidth();
                videoHeight = mp.getVideoHeight();
                fitVideo();
                updateProgress();
                if (savedPosition > 0 && !finished) {
                    seekPosition(Math.min(savedPosition, Math.max(0, mp.getDuration() - 1)));
                } else maybeStart();
            });
            created.setOnSeekCompleteListener(mp -> {
                if (player != mp || failed) return;
                handler.removeCallbacks(seekTimeout);
                restoringPosition = false;
                updateProgress();
                maybeStart();
            });
            created.setOnVideoSizeChangedListener((mp, w, h) -> {
                if (player != mp) return;
                videoWidth = w;
                videoHeight = h;
                fitVideo();
            });
            created.setOnCompletionListener(mp -> {
                if (player != mp || failed) return;
                finished = true;
                state.pauseRequested();
                abandonAudioFocus();
                keepScreenOn(false);
                playback.setText(text("ניגון חוזר", "Replay"));
                status.setText(text("הסרטון הסתיים", "Video finished"));
                status.setVisibility(View.VISIBLE);
                progress.setProgress(1000);
                savedPosition = mp.getDuration();
                elapsed.setText(time(savedPosition) + " / " + time(savedPosition));
            });
            created.setOnErrorListener((mp, what, extra) -> { if (player == mp) fail(false); return true; });
            created.setOnInfoListener((mp, what, extra) -> {
                if (player == mp && prepared && !failed) {
                    if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) loading.setVisibility(View.VISIBLE);
                    else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) loading.setVisibility(View.GONE);
                }
                return false;
            });
            // Original signed CDN URL; no account cookie, new API or resolver.
            created.setDataSource(this, Uri.parse(source), Collections.singletonMap("android-allow-cross-domain-redirect", "0"));
            handler.postDelayed(prepareTimeout, 30000L);
            created.prepareAsync();
        } catch (Exception ignored) { fail(false); }
    }

    private void maybeStart() {
        if (!state.canStart() || !hasWindowFocus() || restoringPosition || player == null || isFinishing()) return;
        if (!ensurePlaybackIdentity()) return;
        if (!focusHeld) {
            try { focusHeld = audio != null && audio.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED; }
            catch (RuntimeException ignored) { focusHeld = false; }
            if (!focusHeld) {
                state.pauseRequested();
                status.setText(text("לא ניתן לנגן כרגע. נסה שוב אחרי סיום השמע באפליקציה האחרת.",
                        "Try Play again after audio in the other app has finished."));
                status.setVisibility(View.VISIBLE);
                return;
            }
        }
        try {
            if (finished) {
                finished = false;
                seekPosition(0);
                return;
            }
            player.start();
            status.setVisibility(View.GONE);
            playback.setText(text("השהיה", "Pause"));
            keepScreenOn(true);
            handler.removeCallbacks(tick);
            handler.post(tick);
        } catch (IllegalStateException ignored) { fail(false); }
    }

    private void toggle() {
        if (!prepared || player == null || failed) return;
        if (!ensurePlaybackIdentity()) return;
        try {
            if (state.playbackRequested()) {
                state.pauseRequested();
                pauseMedia();
            } else {
                state.playRequested();
                maybeStart();
            }
        } catch (IllegalStateException ignored) { fail(false); }
    }

    private void updateDetails(){
        if(creatorLabel!=null){creatorLabel.setText(author==null?"":"@"+author);creatorLabel.setVisibility(author==null?View.GONE:View.VISIBLE);}
    }
    private void updateMute(){
        if(muteButton==null)return;
        CabessaUi.setIcon(muteButton,muted?CabessaUi.Icon.SOUND_OFF:CabessaUi.Icon.SOUND_ON,true);
        muteButton.setContentDescription(muted?text("בטל השתקה","Unmute"):text("השתקה","Mute"));
        muteButton.setEnabled(prepared&&!failed);
    }
    private void applyVolume(){
        if(player==null||!prepared)return;
        try{float volume=muted?0f:1f;player.setVolume(volume,volume);}
        catch(IllegalStateException error){fail(false);}
    }
    private void share(){
        String link=ReelDetails.shareUrl(code);
        if(link==null||source==null||failed||!hasWindowFocus()||isFinishing())return;
        state.pauseRequested();pauseMedia();
        try{
            Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,link);
            startActivity(Intent.createChooser(send,text("שיתוף קישור","Share link")));
        }catch(RuntimeException error){
            Toast.makeText(this,text("לא ניתן לשתף כרגע","Unable to share right now"),Toast.LENGTH_SHORT).show();
        }
    }

    private void seekPosition(long position) {
        savedPosition = Math.max(0, position);
        restoringPosition = true;
        handler.removeCallbacks(seekTimeout);
        handler.postDelayed(seekTimeout, 10000L);
        player.seekTo(savedPosition, MediaPlayer.SEEK_CLOSEST);
    }

    private void pauseMedia() {
        if (player != null && prepared) {
            try {
                if (player.isPlaying()) player.pause();
                playback.setText(text(finished ? "ניגון חוזר" : "ניגון", finished ? "Replay" : "Play"));
                rememberPosition();
                updateProgress();
            } catch (IllegalStateException ignored) { fail(false); }
        }
        abandonAudioFocus();
        keepScreenOn(false);
        handler.removeCallbacks(tick);
    }

    private void rememberPosition() {
        if (!prepared || player == null || restoringPosition) return;
        try { savedPosition = Math.max(0, player.getCurrentPosition()); }
        catch (IllegalStateException ignored) {}
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!prepared || player == null || failed) return;
            if (!ensurePlaybackIdentity()) return;
            updateProgress();
            try { if (player != null && player.isPlaying()) handler.postDelayed(this, 300); }
            catch (IllegalStateException ignored) { fail(false); }
        }
    };

    private void updateProgress() {
        if (seeking || player == null || !prepared) return;
        try {
            int duration = player.getDuration();
            int position = player.getCurrentPosition();
            if (duration > 0) progress.setProgress((int) (position * 1000L / duration));
            elapsed.setText(time(position) + " / " + time(duration));
        } catch (IllegalStateException ignored) { fail(false); }
    }

    private void fitVideo() {
        if (texture == null || videoWidth <= 0 || videoHeight <= 0 || texture.getWidth() <= 0 || texture.getHeight() <= 0) return;
        float width = texture.getWidth();
        float height = texture.getHeight();
        float screenAspect=width/height,videoAspect=(float)videoWidth/videoHeight;
        // Fill near-matching portrait footage; preserve wider or unusually tall content.
        boolean closePortrait=videoAspect<1f&&screenAspect<1f&&Math.abs(videoAspect/screenAspect-1f)<.16f;
        float scale=closePortrait?Math.max(width/videoWidth,height/videoHeight):Math.min(width/videoWidth,height/videoHeight);
        Matrix matrix = new Matrix();
        matrix.setScale(videoWidth * scale / width, videoHeight * scale / height, width / 2f, height / 2f);
        texture.setTransform(matrix);
    }

    private boolean ensurePlaybackIdentity() {
        if (handoff != null && handoff.validIdentity()) return true;
        expirePlaybackIdentity();
        return false;
    }

    /** Saved URLs and stopped-source flags cannot recreate an account capability. */
    private void expirePlaybackIdentity() {
        lookupPending=false;pendingPlayerAction=0;
        dismissSecondaryDialog();
        if(commentsDialog!=null)commentsDialog.dismiss();
        if(social!=null){social.detach(false);social=null;}
        SharedReelLoader.cancel(this);ReelNativeRoutes.closeFor(this);
        source=null;author=null;code=null;
        getIntent().removeExtra(EXTRA_SOURCE);getIntent().removeExtra(EXTRA_AUTHOR);getIntent().removeExtra(EXTRA_CODE);
        getIntent().putExtra(EXTRA_LOOKUP,false);
        if(handoff!=null)handoff.close();
        fail(false);updateDetails();socialChanged();
        status.setText(text("הצפייה הזו אינה זמינה עוד. חזור לחשבון המחובר ופתח שוב את הסרטון.",
                "This viewing session has ended. Return to the signed-in account and reopen the video."));
        status.setVisibility(View.VISIBLE);
    }

    private void fail(boolean sourceBusy) {
        if (failed) return;
        failed = true;
        state.fail();
        updateDetails();socialChanged();
        if(social!=null)social.pause();
        releaseMedia();
        loading.setVisibility(View.GONE);
        status.setText(sourceBusy
                ? text("לא ניתן להשהות את הסרטון הקודם. חזור לסטורי ונסה שוב.", "Couldn't pause the previous video. Return to the Story and try again.")
                : text("הסרטון אינו זמין. ייתכן שנמחק, שהגישה אליו מוגבלת, או שאין חיבור.", "This video is unavailable. It may be deleted, restricted, or offline."));
        status.setVisibility(View.VISIBLE);
        playback.setEnabled(false);
        progress.setEnabled(false);
    }

    private void releaseMedia() {
        handler.removeCallbacksAndMessages(null);
        prepared = false;
        updateMute();
        restoringPosition = false;
        state.mediaReleased();
        abandonAudioFocus();
        keepScreenOn(false);
        if (player != null) {
            MediaPlayer old = player;
            player = null;
            old.setOnPreparedListener(null);
            old.setOnCompletionListener(null);
            old.setOnErrorListener(null);
            old.setOnInfoListener(null);
            old.setOnVideoSizeChangedListener(null);
            old.setOnSeekCompleteListener(null);
            try { old.release(); } catch (RuntimeException ignored) {}
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
    }

    private void abandonAudioFocus() {
        if (audio != null && focusRequest != null && focusHeld) {
            try { audio.abandonAudioFocusRequest(focusRequest); } catch (RuntimeException ignored) {}
        }
        focusHeld = false;
    }

    private void keepScreenOn(boolean enabled) {
        if (enabled) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private TextView label(String value, int sp) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(sp);
        label.setTextColor(Color.WHITE);
        label.setGravity(Gravity.CENTER_VERTICAL);
        return label;
    }

    private String text(String he, String en) { return SingleReelPlayer.text(this, he, en); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private String time(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
