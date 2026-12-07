package com.adminhelper.karateauto;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Handler;
import android.os.SystemClock;
import java.util.*;

/** Runs on the service main thread; capture publishes immutable snapshots. */
final class PianoController {
    static final int MAX_AGE=100, CHUNK=24, HOLD_GRACE=40, LATE_Y=620, MAX_TIMED=650, JOIN_DELAY=2, LANE_GAP=45;
    static final class Snapshot {
        final AutoService.Region region;final PianoDetector.Frame frame;final long time,session;
        Snapshot(AutoService.Region r,PianoDetector.Frame f,long t,long session){region=r;frame=f;time=t;this.session=session;}
    }
    static final class Hold {
        final int lane,y;final float x,sy;final long start;float endpoint;long lastBlue,deadline;GestureDescription.StrokeDescription stroke;
        Hold(int lane,int y,float x,float sy,long start,long deadline,GestureDescription.StrokeDescription stroke){this.deadline=deadline;this.lane=lane;this.y=y;this.x=x;this.sy=sy;this.start=start;this.lastBlue=start;this.endpoint=x+2;this.stroke=stroke;}
    }
    volatile Snapshot latest;private final AutoService service;private final Handler handler;
    private final Map<Integer,Hold> holds=new HashMap<>();private final PianoRateLimiter presses=new PianoRateLimiter();
    private final Set<Long> played=new HashSet<>();private final long[] lastLane=new long[4];
    private boolean busy;private long session=-1,retryAt=0,lastFailureAt=0,failedFrame=-1;private Snapshot motionFrame;private double speed=0;private int failures=0;private String failure="";String status="PIANO / WAIT";
    PianoController(AutoService service,Handler handler){this.service=service;this.handler=handler;}
    boolean draining(){return busy||!holds.isEmpty();}
    void publish(Snapshot s){latest=s;}
    static Path path(float x,float y){Path p=new Path();p.moveTo(x,y);return p;}
    // A stationary continuing stroke can generate no MotionEvents and be cancelled by Android.
    // Alternate two integer endpoints, only 2 physical pixels apart, so each chunk emits a MOVE.
    static Path holdPath(float from,float to,float y){Path p=path(from,y);p.lineTo(to,y);return p;}
    private void failed(String reason,Collection<Long> attempted,long frameTime){
        android.util.Log.w("KarateAuto",reason+" frame="+frameTime+" newNotes="+attempted.size()+" holds="+holds.size());
        busy=false;holds.clear();long now=SystemClock.uptimeMillis();
        if(now-lastFailureAt>1000)failures=0;
        lastFailureAt=now;failures++;failure=reason;status=reason;
        failedFrame=frameTime;retryAt=now+8;played.removeAll(attempted);
        if(failures>=3)service.stopAuto();
    }
    // Estimate scrolling in normalized pixels/ms from persistent note edges.
    private void observe(Snapshot s){
        if(s==null||!s.frame.hud||s==motionFrame)return;
        Snapshot old=motionFrame;motionFrame=s;
        if(old==null||old.session!=s.session){speed=0;return;}
        long dt=s.time-old.time;if(dt<8||dt>120){if(dt>120)speed=0;return;}
        List<Double> samples=new ArrayList<>();
        for(PianoDetector.Note n:s.frame.notes)for(PianoDetector.Note p:old.frame.notes){
            if(n.id!=p.id||n.lane!=p.lane||n.kind!=p.kind)continue;
            if(p.bottom>=790||n.bottom>=790)continue;
            double v=(n.bottom-p.bottom)/(double)dt;
            if(v>=.12&&v<=5) samples.add(v);
        }
        if(samples.isEmpty())return;
        Collections.sort(samples);double v=samples.get(samples.size()/2);
        speed=speed<=0?v:.55*speed+.45*v;
    }
    private static int targetY(PianoDetector.Note n){
        // Use the midpoint normally; if already late, stay inside the visible tile.
        int y=Math.max(PianoDetector.LINE,n.top+12);
        if(n.kind==PianoDetector.LONG)y=Math.max(y,n.head());
        return y<=LATE_Y&&y<=n.bottom-8?y:-1;
    }
    private long holdDuration(PianoDetector.Note n,int y,long age){
        if(speed<=0||n.top<=6)return -1;
        return Math.max(25,Math.round((y-n.top)/speed)-Math.max(0,age)+8);
    }
    private boolean canTimeHold(PianoDetector.Note n,Snapshot s,long duration){
        if(duration<25||duration>MAX_TIMED||speed<=0)return false;
        // Do not monopolize dispatch if another lane will need a new press before release.
        if(duration+35>=PianoDetector.LINE/speed)return false;
        for(PianoDetector.Note other:s.frame.notes){
            if(other.id==n.id||played.contains(other.id))continue;
            double arrival=(PianoDetector.LINE-other.head())/speed;
            if(arrival> -20&&arrival<duration+35)return false;
            if(other.head()>=PianoDetector.LINE-12&&targetY(other)>=0)return false;
        }
        return true;
    }
    void pump(boolean active,AutoService.Region region,long epoch,boolean allowed){
        long now=SystemClock.uptimeMillis();Snapshot s=latest;
        if(active&&allowed&&s!=null&&s.session==epoch)observe(s);
        if(busy)return;
        boolean fresh=active&&allowed&&s!=null&&s.session==epoch&&s.region==region&&now-s.time<=MAX_AGE&&s.frame.hud;
        if(session!=epoch&&holds.isEmpty()){session=epoch;played.clear();Arrays.fill(lastLane,-10000);if(active){failure="";failures=0;retryAt=0;failedFrame=-1;}}
        if(now<retryAt&&holds.isEmpty())return;
        if(s!=null&&s.time<=failedFrame&&holds.isEmpty())return;
        List<Long> attempted=new ArrayList<>();
        presses.count(now);
        try {
        GestureDescription.Builder builder=new GestureDescription.Builder();int strokes=0;Set<Integer> blocked=new HashSet<>();
        final boolean joining=!holds.isEmpty();
        // Android's continuation validator counts every point at t=0, including new pointers.
        // The first step must therefore contain ONLY the previously held pointers.
        // New DOWN events begin at a separate key time; all surviving holds end at CHUNK.
        final int startDelay=joining?JOIN_DELAY:0;
        // Continue every existing pointer in the same gesture, including when tapping another lane.
        Iterator<Hold> it=holds.values().iterator();
        while(it.hasNext()){
            Hold h=it.next();blocked.add(h.lane);
            if(fresh&&s.frame.blueAt(h.lane,h.y))h.lastBlue=now;
            boolean keep=active&&allowed&&session==epoch&&now-h.start<6000&&(h.deadline>0?now+CHUNK<h.deadline:(now-h.start<70||now-h.lastBlue<HOLD_GRACE));
            float end=h.endpoint==h.x?h.x+2:h.x;
            GestureDescription.StrokeDescription next=h.stroke.continueStroke(holdPath(h.endpoint,end,h.sy),0,keep?CHUNK:8,keep);
            builder.addStroke(next);strokes++;if(keep){h.stroke=next;h.endpoint=end;}else it.remove();
        }
        if(fresh&&session==epoch){
            List<PianoDetector.Note> candidates=new ArrayList<>();
            for(PianoDetector.Note n:s.frame.notes){
                if(played.contains(n.id)||blocked.contains(n.lane)||now-lastLane[n.lane]<LANE_GAP)continue;
                // Hit when the note's center (or the long note's head) reaches the screen midpoint.
                if(n.head()<PianoDetector.LINE-12||targetY(n)<0)continue;
                candidates.add(n);
            }
            candidates.sort((a,b)->Integer.compare(b.head(),a.head()));
            for(PianoDetector.Note n:candidates){
                if(presses.count(now)>=PianoRateLimiter.LIMIT||blocked.contains(n.lane))continue;
                int y=targetY(n);
                float x=Math.round(region.left+region.width*(n.lane+.5f)/4f),sy=Math.round(region.top+region.height*y/800f);
                if(service.panelOver(x,sy)||!presses.acquire(now))continue;
                boolean hold=n.kind==PianoDetector.LONG;
                long duration=hold?holdDuration(n,y,now-s.time):-1;
                boolean timed=hold&&strokes==0&&candidates.size()==1&&canTimeHold(n,s,duration);
                boolean continuing=hold&&!timed;
                GestureDescription.StrokeDescription stroke=new GestureDescription.StrokeDescription(continuing?holdPath(x,x+2,sy):path(x,sy),startDelay,timed?duration:hold?CHUNK-startDelay:8,continuing);
                builder.addStroke(stroke);strokes++;blocked.add(n.lane);played.add(n.id);attempted.add(n.id);lastLane[n.lane]=now;
                if(continuing)holds.put(n.lane,new Hold(n.lane,y,x,sy,now+startDelay,duration>0?now+startDelay+duration:-1,stroke));
                if(timed)break;
            }
        }
        status=!active?(failure.isEmpty()?"PIANO / OFF":failure):!allowed?"APP WAIT":!fresh?"PIANO / HUD OR FRAME WAIT":"PIANO / "+presses.count(now)+"/"+PianoRateLimiter.LIMIT+" · HOLD "+holds.size()+(failure.isEmpty()?"":" · RETRY "+failures);
        if(strokes==0)return;
        busy=true;
        final long frameTime=s==null?-1:s.time;
        final String phase=joining?(attempted.isEmpty()?"CONTINUE":"JOIN"):holds.isEmpty()?"TAP/TIMED":"START HOLD";
        try{
            boolean sent=service.dispatchGesture(builder.build(),new AccessibilityService.GestureResultCallback(){
                @Override public void onCompleted(GestureDescription g){busy=false;failure="";}
                @Override public void onCancelled(GestureDescription g){failed("GESTURE CANCELLED / "+phase,attempted,frameTime);}
            },handler);
            if(!sent)failed("GESTURE REJECTED / "+phase,attempted,frameTime);
        }catch(RuntimeException e){android.util.Log.w("KarateAuto","Piano gesture failed",e);failed("GESTURE ERROR",attempted,frameTime);}
        } catch(RuntimeException e){android.util.Log.w("KarateAuto","Piano gesture construction failed",e);failed("GESTURE BUILD ERROR",attempted,s==null?-1:s.time);}
    }
}
