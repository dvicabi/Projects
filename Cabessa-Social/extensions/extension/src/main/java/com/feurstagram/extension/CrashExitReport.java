package com.feurstagram.extension;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Explicit, bounded, read-only diagnostics from Android's own process-exit history.
 * No logcat permissions, exception text, stack traces, account identifiers or network. */
final class CrashExitReport {
    private static final int LIMIT=12;
    private static final AtomicBoolean READING=new AtomicBoolean();
    private CrashExitReport(){}
    static void show(Activity activity,Dialog source){
        if(!Activities.hasWindow(activity)||source==null||!source.isShowing())return;
        if(Build.VERSION.SDK_INT<30){
            Toast.makeText(activity,Settings.label(activity,"Requires Android 11 or newer.","נדרש Android 11 ומעלה."),Toast.LENGTH_LONG).show();
            return;
        }
        if(!READING.compareAndSet(false,true))return;
        final Context app=activity.getApplicationContext();
        final WeakReference<Activity> owner=new WeakReference<>(activity);
        final WeakReference<Dialog> origin=new WeakReference<>(source);
        final Handler main=new Handler(Looper.getMainLooper());
        Thread worker=new Thread(()->{
            String report;
            try{report=read(app);}catch(RuntimeException|LinkageError failure){
                report="cabessa-exit-report-v1\nstatus=unavailable";
            }
            final String value=report;
            READING.set(false);
            main.post(()->{
                Activity current=owner.get();Dialog dialog=origin.get();
                if(!Activities.hasWindow(current)||dialog==null||!dialog.isShowing())return;
                try{
                    new AlertDialog.Builder(current)
                        .setTitle(Settings.label(current,"Recent process exits","קריסות ויציאות אחרונות"))
                        .setMessage(value)
                        .setPositiveButton(Settings.label(current,"Copy report","העתק דוח"),(d,w)->{
                            try{
                                ClipboardManager clipboard=(ClipboardManager)current.getSystemService(Context.CLIPBOARD_SERVICE);
                                if(clipboard!=null)clipboard.setPrimaryClip(ClipData.newPlainText("Cabessa exit report",value));
                            }catch(RuntimeException ignored){}
                        })
                        .setNegativeButton(android.R.string.cancel,null).show();
                }catch(RuntimeException ignored){/* host window may have gone away */}
            });
        },"CabessaExitReport");
        worker.setDaemon(true);
        try{worker.start();}catch(RuntimeException|LinkageError failure){READING.set(false);}
    }
    private static String read(Context app){
        ActivityManager manager=(ActivityManager)app.getSystemService(Context.ACTIVITY_SERVICE);
        if(manager==null)return "cabessa-exit-report-v1\nstatus=unavailable";
        String pkg=app.getPackageName();
        List<ApplicationExitInfo> entries=manager.getHistoricalProcessExitReasons(pkg,0,LIMIT);
        StringBuilder out=new StringBuilder("cabessa-exit-report-v1\nrelease=").append(Config.RELEASE_VERSION)
            .append("\nandroid_api=").append(Build.VERSION.SDK_INT).append("\ntimestamp=unix_ms");
        if(entries==null||entries.isEmpty())return out.append("\nstatus=no_records_available").toString();
        int count=0;
        for(ApplicationExitInfo entry:entries){
            if(entry==null)continue;
            if(count++>=LIMIT)break;
            out.append("\n").append(entry.getTimestamp())
                .append(" ").append(ExitReasonSummary.label(entry.getReason()))
                .append(" reason=").append(entry.getReason())
                .append(" status=").append(entry.getStatus())
                .append(" process=").append(pkg.equals(entry.getProcessName())?"main":"secondary")
                .append(" pss_kb=").append(entry.getPss())
                .append(" rss_kb=").append(entry.getRss());
        }
        return out.toString();
    }
}
