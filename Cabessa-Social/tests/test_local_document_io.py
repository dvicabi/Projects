"""SAF resource boundaries with blocking/erroring provider and main-loop doubles.

These tests run the production job implementation, including actual Java worker
threads. Providers deliberately ignore interruption, delay cancellation, fail
closure, and race completion against the main-thread callback.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS = {
    'android/net/Uri.java': '''package android.net;
public final class Uri {
 private final java.net.URI value;private Uri(String value){this.value=java.net.URI.create(value);}
 public static Uri parse(String value){return new Uri(value);}
 public String getScheme(){return value.getScheme();}public String getAuthority(){return value.getRawAuthority();}
 public String getFragment(){return value.getFragment();}public String toString(){return value.toString();}
}''',
    'android/content/Context.java': '''package android.content;
public class Context {
 private final ContentResolver resolver;public Context(ContentResolver resolver){this.resolver=resolver;}
 public Context getApplicationContext(){return this;}public ContentResolver getContentResolver(){return resolver;}
}''',
    'android/content/ContentResolver.java': '''package android.content;
public abstract class ContentResolver {
 public abstract android.os.ParcelFileDescriptor openFileDescriptor(android.net.Uri uri,String mode,
   android.os.CancellationSignal signal)throws java.io.FileNotFoundException;
}''',
    'android/os/Looper.java': '''package android.os;
public final class Looper {private static final Looper MAIN=new Looper();public static Looper getMainLooper(){return MAIN;}}''',
    'android/os/Handler.java': '''package android.os;
import java.util.*;import java.util.concurrent.*;
public final class Handler {
 public static final Thread MAIN=Thread.currentThread();
 private static final Queue<Runnable> READY=new ConcurrentLinkedQueue<>();
 private static final Map<Runnable,Long> DELAYED=new LinkedHashMap<>();
 public static volatile long lastDelay;
 public Handler(Looper looper){}
 public boolean post(Runnable task){READY.add(task);return true;}
 public boolean postDelayed(Runnable task,long delay){synchronized(DELAYED){DELAYED.put(task,delay);lastDelay=delay;}return true;}
 public void removeCallbacks(Runnable task){READY.remove(task);synchronized(DELAYED){DELAYED.remove(task);}}
 public static void drain(){if(Thread.currentThread()!=MAIN)throw new AssertionError("wrong main loop");Runnable task;while((task=READY.poll())!=null)task.run();}
 public static void timeout(){List<Runnable> tasks;synchronized(DELAYED){tasks=new ArrayList<>(DELAYED.keySet());DELAYED.clear();}for(Runnable task:tasks)task.run();}
}''',
    'android/os/CancellationSignal.java': '''package android.os;
public final class CancellationSignal {
 public volatile boolean cancelled;public Runnable listener;
 public void cancel(){cancelled=true;if(listener!=null)listener.run();}
}''',
    'android/os/OperationCanceledException.java': '''package android.os;
public final class OperationCanceledException extends RuntimeException {}''',
    'android/os/ParcelFileDescriptor.java': '''package android.os;
import java.io.*;
public class ParcelFileDescriptor implements Closeable {
 public final InputStream input;public final OutputStream output;public volatile boolean closed;
 public volatile int closes;public boolean failClose;
 public ParcelFileDescriptor(InputStream input,OutputStream output){this.input=input;this.output=output;}
 public synchronized void close()throws IOException {closes++;if(failClose)throw new IOException("SYNTHETIC_PRIVATE_URI");
  if(closed)return;closed=true;if(input!=null)input.close();if(output!=null)output.close();}
 public static final class AutoCloseInputStream extends InputStream {
  private final ParcelFileDescriptor descriptor;public AutoCloseInputStream(ParcelFileDescriptor descriptor){this.descriptor=descriptor;}
  public int read()throws IOException{return descriptor.input.read();}
  public int read(byte[] data,int offset,int length)throws IOException{return descriptor.input.read(data,offset,length);}
  public void close()throws IOException{descriptor.close();}
 }
 public static final class AutoCloseOutputStream extends OutputStream {
  private final ParcelFileDescriptor descriptor;public AutoCloseOutputStream(ParcelFileDescriptor descriptor){this.descriptor=descriptor;}
  public void write(int value)throws IOException{descriptor.output.write(value);}
  public void write(byte[] data,int offset,int length)throws IOException{descriptor.output.write(data,offset,length);}
  public void flush()throws IOException{descriptor.output.flush();}
  public void close()throws IOException{descriptor.close();}
 }
}''',
    'com/feurstagram/extension/ContentPreferencesBackup.java': '''package com.feurstagram.extension;
final class ContentPreferencesBackup {static final int MAX_BYTES=2*1024*1024;}''',
}
HARNESS = r'''package com.feurstagram.extension;
import android.content.*;import android.net.*;import android.os.*;
import java.io.*;import java.lang.reflect.*;import java.nio.charset.StandardCharsets;
import java.util.*;import java.util.concurrent.*;
public final class DocumentHarness {
 static final Uri URI=Uri.parse("content://synthetic.documents/selected");
 static final int MAX=ContentPreferencesBackup.MAX_BYTES;
 static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
 static void waitFor(CountDownLatch latch){try{check(latch.await(3,TimeUnit.SECONDS),"latch deadline");}catch(InterruptedException e){throw new AssertionError(e);}}
 static void awaitIgnoringInterrupts(CountDownLatch latch){while(true)try{latch.await();return;}catch(InterruptedException ignored){}}
 static void join(LocalDocumentIO.Job job){try{Field field=job.getClass().getDeclaredField("worker");field.setAccessible(true);Thread thread=(Thread)field.get(job);
  if(thread!=null){thread.join(3000);check(!thread.isAlive(),"worker did not finish");}}catch(ReflectiveOperationException|InterruptedException e){throw new AssertionError(e);}}
 static void awaitSlot(){long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(System.nanoTime()<end){
  try{Field f=LocalDocumentIO.class.getDeclaredField("active");f.setAccessible(true);if(f.get(null)==null)return;}
  catch(ReflectiveOperationException e){throw new AssertionError(e);}java.util.concurrent.locks.LockSupport.parkNanos(1000000);
 }throw new AssertionError("slot did not clear");}
 static final class Result implements LocalDocumentIO.Callback {
  int count;boolean success;byte[] data;
  public void complete(byte[] data,boolean success){check(Thread.currentThread()==Handler.MAIN,"callback was not on main");
   count++;check(count==1,"callback delivered twice");this.data=data;this.success=success;}
  void done(boolean expected){Handler.drain();check(count==1&&success==expected,"unexpected completion");if(!success)check(data==null,"failure leaked partial data");}
 }
 static class Resolver extends ContentResolver {
  volatile int opens;volatile String mode;volatile CancellationSignal signal;volatile ParcelFileDescriptor descriptor;
  CountDownLatch opened=new CountDownLatch(1),release;Runnable cancelListener;boolean returnNull,failOpen;
  Resolver(byte[] data){descriptor=new ParcelFileDescriptor(new ByteArrayInputStream(data),new ByteArrayOutputStream());}
  public ParcelFileDescriptor openFileDescriptor(Uri uri,String mode,CancellationSignal signal)throws FileNotFoundException{
   check(Thread.currentThread()!=Handler.MAIN,"provider open ran on main");opens++;this.mode=mode;this.signal=signal;signal.listener=cancelListener;
   opened.countDown();if(release!=null)awaitIgnoringInterrupts(release);if(failOpen)throw new FileNotFoundException("SYNTHETIC_PRIVATE_URI");
   return returnNull?null:descriptor;
  }
 }
 static final class BlockingInput extends InputStream {
  final CountDownLatch reading=new CountDownLatch(1),closed=new CountDownLatch(1);
  public int read(){reading.countDown();awaitIgnoringInterrupts(closed);return -1;}
  public void close(){closed.countDown();}
 }
 static void immediateRead(byte[] bytes,boolean success){Resolver resolver=new Resolver(bytes);Result result=new Result();
  LocalDocumentIO.Job job=LocalDocumentIO.read(new Context(resolver),URI,result);join(job);result.done(success);
  check("r".equals(resolver.mode)&&resolver.descriptor.closed,"read mode/closure");
  if(success)check(Arrays.equals(bytes,result.data),"read bytes changed");}
 public static void main(String[] args){
  // Initialize the fake main loop from the test/UI thread before any worker.
  check(Thread.currentThread()==Handler.MAIN,"main setup");
  switch(args[0]){
   case "read_bounds":immediateRead(new byte[0],true);immediateRead(new byte[MAX],true);immediateRead(new byte[MAX+1],false);break;
   case "invalid":{
    Resolver resolver=new Resolver(new byte[1]);Context context=new Context(resolver);
    for(Uri uri:new Uri[]{null,Uri.parse("file:///private/data"),Uri.parse("https://private.invalid/data"),
      Uri.parse("content:/no-authority"),Uri.parse("content://synthetic.documents/file#fragment"),
      Uri.parse("content://synthetic.documents/"+"a".repeat(8193))}){
     Result result=new Result();LocalDocumentIO.read(context,uri,result);result.done(false);
    }
    for(byte[] bytes:new byte[][]{null,new byte[MAX+1]}){Result result=new Result();LocalDocumentIO.write(context,URI,bytes,result);result.done(false);}
    Result missing=new Result();LocalDocumentIO.read(null,URI,missing);missing.done(false);check(resolver.opens==0,"invalid input opened provider");break;
   }
   case "write_snapshot":{
    Resolver resolver=new Resolver(new byte[0]);resolver.release=new CountDownLatch(1);Context context=new Context(resolver);
    byte[] approved="approved export".getBytes(StandardCharsets.UTF_8);byte[] expected=approved.clone();Result result=new Result();
    LocalDocumentIO.Job job=LocalDocumentIO.write(context,URI,approved,result);waitFor(resolver.opened);Arrays.fill(approved,(byte)'x');
    Handler.drain();check(result.count==0,"success before provider open completed");resolver.release.countDown();join(job);result.done(true);
    check("wt".equals(resolver.mode)&&resolver.descriptor.closed,"write truncation/closure");
    check(Arrays.equals(expected,((ByteArrayOutputStream)resolver.descriptor.output).toByteArray()),"caller changed approved bytes");
    check(result.data==null,"write exposed its private buffer");break;
   }
   case "write_failures":{
    for(String mode:new String[]{"write","flush","close"}){
     Resolver resolver=new Resolver(new byte[0]);
     resolver.descriptor=new ParcelFileDescriptor(null,new OutputStream(){
      public void write(int value)throws IOException{if("write".equals(mode))throw new IOException("SYNTHETIC_PRIVATE_URI");}
      public void flush()throws IOException{if("flush".equals(mode))throw new IOException("SYNTHETIC_PRIVATE_URI");}
     });resolver.descriptor.failClose="close".equals(mode);Result result=new Result();
     LocalDocumentIO.Job job=LocalDocumentIO.write(new Context(resolver),URI,new byte[]{1,2,3},result);join(job);result.done(false);
    }break;
   }
   case "open_failure":{
    for(boolean isNull:new boolean[]{false,true}){Resolver resolver=new Resolver(new byte[0]);resolver.returnNull=isNull;resolver.failOpen=!isNull;
     Result result=new Result();LocalDocumentIO.Job job=LocalDocumentIO.read(new Context(resolver),URI,result);join(job);result.done(false);}
    immediateRead(new byte[]{4},true);break;
   }
   case "read_failure":{
    Resolver resolver=new Resolver(new byte[0]);resolver.descriptor=new ParcelFileDescriptor(new InputStream(){
     int calls;public int read()throws IOException{if(calls++==4)throw new IOException("SYNTHETIC_PRIVATE_URI");return 1;}
    },null);Result result=new Result();LocalDocumentIO.Job job=LocalDocumentIO.read(new Context(resolver),URI,result);
    join(job);result.done(false);check(resolver.descriptor.closed,"read error leaked descriptor");break;
   }
   case "queued_success":{
    Resolver resolver=new Resolver(new byte[]{8});Result result=new Result();LocalDocumentIO.Job job=LocalDocumentIO.read(new Context(resolver),URI,result);
    join(job);check(result.count==0,"callback did not queue on main");job.cancel();job.cancel();result.done(false);
    Handler.drain();check(result.count==1,"late delivery repeated");immediateRead(new byte[]{9},true);break;
   }
   case "busy_cancel":{
    Resolver resolver=new Resolver(new byte[]{1});resolver.release=new CountDownLatch(1);Context context=new Context(resolver);Result first=new Result();
    LocalDocumentIO.Job job=LocalDocumentIO.read(context,URI,first);waitFor(resolver.opened);
    for(int i=0;i<12;i++){Result busy=new Result();LocalDocumentIO.read(context,URI,busy);busy.done(false);}
    job.cancel();first.done(false);Result stillBusy=new Result();LocalDocumentIO.read(context,URI,stillBusy);stillBusy.done(false);
    check(resolver.opens==1,"busy/cancelled provider caused another worker");resolver.release.countDown();join(job);awaitSlot();
    Handler.drain();check(first.count==1&&resolver.descriptor.closed,"late cancelled result/descriptor");immediateRead(new byte[]{2},true);break;
   }
   case "timeout":{
    Resolver resolver=new Resolver(new byte[0]);resolver.release=new CountDownLatch(1);Result result=new Result();
    LocalDocumentIO.Job job=LocalDocumentIO.read(new Context(resolver),URI,result);waitFor(resolver.opened);
    check(Handler.lastDelay==30000L,"deadline differs from documented30seconds");Handler.timeout();result.done(false);
    Result busy=new Result();LocalDocumentIO.read(new Context(resolver),URI,busy);busy.done(false);check(resolver.opens==1,"timeout freed a live worker slot");
    resolver.release.countDown();join(job);awaitSlot();Handler.drain();check(result.count==1,"late timeout result");break;
   }
   case "blocking_cancel":{
    Resolver resolver=new Resolver(new byte[0]);BlockingInput input=new BlockingInput();resolver.descriptor=new ParcelFileDescriptor(input,null);
    CountDownLatch cancelling=new CountDownLatch(1),cancelRelease=new CountDownLatch(1);
    resolver.cancelListener=()->{check(Thread.currentThread()!=Handler.MAIN,"cancellation ran on main");cancelling.countDown();awaitIgnoringInterrupts(cancelRelease);};
    Result result=new Result();LocalDocumentIO.Job job=LocalDocumentIO.read(new Context(resolver),URI,result);waitFor(input.reading);
    long start=System.nanoTime();job.cancel();check(System.nanoTime()-start<TimeUnit.SECONDS.toNanos(1),"cancel blocked UI");
    result.done(false);waitFor(cancelling);join(job);
    Result busy=new Result();LocalDocumentIO.read(new Context(resolver),URI,busy);busy.done(false);check(resolver.opens==1,"stalled cancel cleanup multiplied workers");
    cancelRelease.countDown();awaitSlot();immediateRead(new byte[]{3},true);break;
   }
   default:throw new AssertionError(args[0]);
  }
  Handler.drain();System.out.println("ok");
 }
}'''


class LocalDocumentIOTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        paths = []
        for name, source in STUBS.items():
            path = Path(cls.tmp.name) / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(source, encoding='utf-8')
            paths.append(str(path))
        harness = Path(cls.tmp.name) / 'DocumentHarness.java'
        harness.write_text(HARNESS, encoding='utf-8')
        subprocess.run(['javac', '-encoding', 'UTF-8', '-d', cls.tmp.name,
                        *paths, str(SRC / 'LocalDocumentIO.java'), str(harness)], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_case(self, case):
        result = subprocess.run(['java', '-cp', self.tmp.name,
                                 'com.feurstagram.extension.DocumentHarness', case],
                                capture_output=True, text=True, timeout=12)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), 'ok')
        self.assertNotIn('SYNTHETIC_PRIVATE_URI', result.stderr)

    def test_exact_limit_needs_eof_and_partial_oversize_bytes_are_not_returned(self):
        self.run_case('read_bounds')

    def test_invalid_scheme_uri_and_write_bounds_never_open_a_provider(self):
        self.run_case('invalid')

    def test_write_owns_approved_bytes_and_succeeds_only_after_close(self):
        self.run_case('write_snapshot')

    def test_write_flush_and_close_errors_are_never_reported_as_success(self):
        self.run_case('write_failures')

    def test_null_or_throwing_provider_releases_slot_without_exposing_error_details(self):
        self.run_case('open_failure')

    def test_partial_read_failure_returns_no_data_and_closes_descriptor(self):
        self.run_case('read_failure')

    def test_cancel_beats_success_waiting_for_main_thread_and_delivers_once(self):
        self.run_case('queued_success')

    def test_busy_rejects_and_cancel_does_not_free_an_unresponsive_worker(self):
        self.run_case('busy_cancel')

    def test_30_second_timeout_fails_promptly_without_starting_more_workers(self):
        self.run_case('timeout')

    def test_provider_cancellation_cannot_block_main_or_accumulate_cleanup_threads(self):
        self.run_case('blocking_cancel')


if __name__ == '__main__':
    unittest.main()
