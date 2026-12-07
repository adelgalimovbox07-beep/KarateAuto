package com.adminhelper.karateauto;
import android.app.*;import android.content.*;import android.content.pm.ServiceInfo;import android.graphics.*;import android.hardware.display.*;import android.media.*;import android.media.projection.*;import android.os.*;import android.util.DisplayMetrics;import android.view.*;import java.nio.ByteBuffer;
public class CaptureService extends Service {
 static volatile boolean running=false;static volatile int captureW,captureH;
 private MediaProjection projection;private VirtualDisplay display;private ImageReader reader;private HandlerThread worker;private Handler work;private boolean closing=false;private long lastFrameStamp=Long.MIN_VALUE,frameSequence=0;private AutoService.Region lastHint;private Detector.Bounds stableBounds;private long pianoEpoch=-1;private PianoDetector.Tracker pianoTracker=new PianoDetector.Tracker();
 @Override public IBinder onBind(Intent i){return null;}
 @Override public int onStartCommand(Intent i,int flags,int id){if(i!=null&&"STOP".equals(i.getAction())){stopSelf();return START_NOT_STICKY;}if(running)return START_NOT_STICKY;if(i==null||i.getParcelableExtra("data")==null){stopSelf();return START_NOT_STICKY;}
  NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("capture","Захват Karate",NotificationManager.IMPORTANCE_LOW));Intent stop=new Intent(this,CaptureService.class).setAction("STOP");PendingIntent pi=PendingIntent.getService(this,5,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);Notification n=new Notification.Builder(this,"capture").setContentTitle("Karate Auto").setContentText("Захват экрана активен").setSmallIcon(android.R.drawable.ic_menu_camera).addAction(new Notification.Action.Builder(null,"Остановить",pi).build()).setOngoing(true).build();
  if(Build.VERSION.SDK_INT>=29)startForeground(11,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);else startForeground(11,n);
  try{DisplayMetrics dm=new DisplayMetrics();getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(dm);captureW=dm.widthPixels;captureH=dm.heightPixels;worker=new HandlerThread("KarateCapture");worker.start();work=new Handler(worker.getLooper());MediaProjectionManager m=getSystemService(MediaProjectionManager.class);projection=m.getMediaProjection(i.getIntExtra("result",Activity.RESULT_OK),(Intent)i.getParcelableExtra("data"));projection.registerCallback(new MediaProjection.Callback(){@Override public void onStop(){stopSelf();}@Override public void onCapturedContentResize(int w,int h){if(w!=captureW||h!=captureH)stopSelf();}},new Handler(Looper.getMainLooper()));reader=ImageReader.newInstance(captureW,captureH,PixelFormat.RGBA_8888,2);reader.setOnImageAvailableListener(this::read,work);display=projection.createVirtualDisplay("KarateAuto",captureW,captureH,dm.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,work);running=true;}catch(Exception e){stopSelf();}return START_NOT_STICKY;
 }
 private void read(ImageReader r){try(Image im=r.acquireLatestImage()){if(im==null)return;AutoService s=AutoService.instance;if(s==null)return;AutoService.Region region=s.region;if(region==null||region.screenW!=captureW||region.screenH!=captureH)return;
  long stamp=im.getTimestamp(),now=SystemClock.uptimeMillis(),ns=System.nanoTime();if(stamp>0&&stamp==lastFrameStamp)return;lastFrameStamp=stamp;long age=stamp>0&&ns>=stamp&&ns-stamp<5_000_000_000L?(ns-stamp)/1_000_000L:0;if(age>100)return;long captured=now-age,seq=++frameSequence;
  Image.Plane p=im.getPlanes()[0];ByteBuffer data=p.getBuffer();int row=p.getRowStride(),pixel=p.getPixelStride();
  Detector.Pixels screen=(x,y)->{int at=y*row+x*pixel;return ((data.get(at)&255)<<16)|((data.get(at+1)&255)<<8)|(data.get(at+2)&255);};
  if(s.pianoMode){long epoch=s.modeSession;if(!s.enabled)return;if(pianoEpoch!=epoch){pianoEpoch=epoch;pianoTracker=new PianoDetector.Tracker();}
   PianoDetector.Pixels normalized=(x,y)->screen.rgb(region.left+Math.min(region.width-1,(int)((x+.5)*region.width/400.)),region.top+Math.min(region.height-1,(int)((y+.5)*region.height/800.)));
   PianoDetector.Frame frame=PianoDetector.analyze(normalized);pianoTracker.update(frame,captured);
   if(s.pianoMode&&s.enabled&&s.modeSession==epoch&&s.region==region)s.piano.publish(new PianoController.Snapshot(region,frame,captured,epoch));return;
  }
  if(lastHint!=region){lastHint=region;stableBounds=null;}
  Detector.Bounds b=Detector.locate(screen,captureW,captureH,region.top);
  // A reinforced block can temporarily obscure the bottom edge of the trunk.
  // Keep the already located canvas while its upper HUD is still in the same position.
  if(stableBounds!=null){final Detector.Bounds old=stableBounds;
   Detector.Pixels fixed=(x,y)->screen.rgb(old.left+Math.min(old.width-1,(int)((x+.5)*old.width/400.)),old.top+Math.min(old.height-1,(int)((y+.5)*old.height/720.)));
   boolean hud=Detector.disk(fixed,0,69)!=null&&Detector.disk(fixed,330,399)!=null;
   if(hud&&(b==null||(Math.abs(b.left-old.left)<=captureW*.018&&Math.abs(b.top-old.top)<=captureW*.012&&Math.abs(b.width-old.width)<=captureW*.02)))b=old;
  }
  if(b==null){if(s.region==region)s.publishReading(region,region,Detector.waitFor("HUD NOT FOUND"),captured,seq);return;}
  stableBounds=b;
  final Detector.Bounds box=b;
  AutoService.Region target=new AutoService.Region(b.left,b.top,b.width,b.height,captureW,captureH);
  Detector.Pixels f=(x,y)->screen.rgb(box.left+Math.min(box.width-1,(int)((x+.5)*box.width/400.)),box.top+Math.min(box.height-1,(int)((y+.5)*box.height/720.)));
  Detector.Reading reading=Detector.analyze(f,s.previous);if(s.region==region)s.publishReading(region,target,reading,captured,seq);
 }catch(Exception ex){android.util.Log.w("KarateAuto","Frame recognition failed",ex);} }
 @Override public void onDestroy(){if(closing)return;closing=true;running=false;AutoService s=AutoService.instance;if(s!=null)s.stopAuto();if(reader!=null)reader.setOnImageAvailableListener(null,null);if(display!=null)display.release();if(reader!=null)reader.close();if(projection!=null)projection.stop();if(worker!=null)worker.quitSafely();stopForeground(true);super.onDestroy();}
}
