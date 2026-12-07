package com.adminhelper.karateauto;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Handler;
import android.os.SystemClock;
import java.util.*;

/** Runs on the service main thread; capture publishes immutable snapshots. */
final class PianoController {
    static final int MAX_AGE=100, CHUNK=24;
    static final class Snapshot {
        final AutoService.Region region;final PianoDetector.Frame frame;final long time,session;
        Snapshot(AutoService.Region r,PianoDetector.Frame f,long t,long session){region=r;frame=f;time=t;this.session=session;}
    }
    static final class Hold {
        final int lane,y;final float x,sy;final long start;GestureDescription.StrokeDescription stroke;
        Hold(int lane,int y,float x,float sy,long start,GestureDescription.StrokeDescription stroke){this.lane=lane;this.y=y;this.x=x;this.sy=sy;this.start=start;this.stroke=stroke;}
    }
    volatile Snapshot latest;private final AutoService service;private final Handler handler;
    private final Map<Integer,Hold> holds=new HashMap<>();private final PianoRateLimiter presses=new PianoRateLimiter();
    private final Set<Long> played=new HashSet<>();private final long[] lastLane=new long[4];
    private boolean busy;private long session=-1;String status="PIANO / WAIT";
    PianoController(AutoService service,Handler handler){this.service=service;this.handler=handler;}
    boolean draining(){return busy||!holds.isEmpty();}
    void publish(Snapshot s){latest=s;}
    static Path path(float x,float y){Path p=new Path();p.moveTo(x,y);return p;}
    void pump(boolean active,AutoService.Region region,long epoch,boolean allowed){
        if(busy)return;
        long now=SystemClock.uptimeMillis();Snapshot s=latest;
        boolean fresh=active&&allowed&&s!=null&&s.session==epoch&&s.region==region&&now-s.time<=MAX_AGE&&s.frame.hud;
        if(session!=epoch&&holds.isEmpty()){session=epoch;played.clear();Arrays.fill(lastLane,-10000);}
        presses.count(now);
        GestureDescription.Builder builder=new GestureDescription.Builder();int strokes=0;Set<Integer> blocked=new HashSet<>();
        // Continue every existing pointer in the same gesture, including when tapping another lane.
        Iterator<Hold> it=holds.values().iterator();
        while(it.hasNext()){
            Hold h=it.next();blocked.add(h.lane);
            boolean keep=fresh&&session==epoch&&now-h.start<3500&&(now-h.start<95||s.frame.blueAt(h.lane,h.y));
            GestureDescription.StrokeDescription next=h.stroke.continueStroke(path(h.x,h.sy),0,CHUNK,keep);
            builder.addStroke(next);strokes++;if(keep)h.stroke=next;else it.remove();
        }
        if(fresh&&session==epoch){
            List<PianoDetector.Note> candidates=new ArrayList<>();
            for(PianoDetector.Note n:s.frame.notes){
                if(played.contains(n.id)||blocked.contains(n.lane)||now-lastLane[n.lane]<65)continue;
                // Hit when the note's center (or the long note's head) reaches the screen midpoint.
                if(n.head()<PianoDetector.LINE-12||n.top>PianoDetector.LINE-8||n.bottom<PianoDetector.LINE+8)continue;
                if(n.kind==PianoDetector.LONG&&n.head()>PianoDetector.LINE+85)continue;
                candidates.add(n);
            }
            candidates.sort((a,b)->Integer.compare(b.head(),a.head()));
            for(PianoDetector.Note n:candidates){
                if(presses.count(now)>=PianoRateLimiter.LIMIT||blocked.contains(n.lane))continue;
                int y=PianoDetector.LINE;
                float x=region.left+region.width*(n.lane+.5f)/4f,sy=region.top+region.height*y/800f;
                if(service.panelOver(x,sy)||!presses.acquire(now))continue;
                boolean hold=n.kind==PianoDetector.LONG;
                GestureDescription.StrokeDescription stroke=new GestureDescription.StrokeDescription(path(x,sy),0,hold?CHUNK:8,hold);
                builder.addStroke(stroke);strokes++;blocked.add(n.lane);played.add(n.id);lastLane[n.lane]=now;
                if(hold)holds.put(n.lane,new Hold(n.lane,y,x,sy,now,stroke));
            }
        }
        status=!active?"PIANO / OFF":!allowed?"APP WAIT":!fresh?"PIANO / HUD OR FRAME WAIT":"PIANO / "+presses.count(now)+"/15 · HOLD "+holds.size();
        if(strokes==0)return;
        busy=true;
        try{
            boolean sent=service.dispatchGesture(builder.build(),new AccessibilityService.GestureResultCallback(){
                @Override public void onCompleted(GestureDescription g){busy=false;}
                @Override public void onCancelled(GestureDescription g){busy=false;holds.clear();status="GESTURE CANCELLED";service.stopAuto();}
            },handler);
            if(!sent){busy=false;holds.clear();status="GESTURE REJECTED";service.stopAuto();}
        }catch(RuntimeException e){busy=false;holds.clear();status="GESTURE ERROR";service.stopAuto();}
    }
}
