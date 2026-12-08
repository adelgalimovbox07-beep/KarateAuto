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
    private GestureDescription.StrokeDescription ribbonStroke;
    private float ribbonX,ribbonY;private int ribbonAnchor=PianoDetector.LINE;private PianoSpecial.Ribbon lastRibbon;
    private long ribbonTime=-1,ribbonSeen=-1,ribbonEnded=-10000,bigLast=-10000,bigFrame=-1;
    private double ribbonVelocity=0;
    private int bigRemaining=-1,bigLeft=-1,bigTop=-1,bigMissing=0;
    private long lastTapFrame=-1,lastTapComplete=-1;
    private boolean busy;private long session=-1,retryAt=0,lastFailureAt=0,failedFrame=-1;private Snapshot motionFrame;private double speed=0;private int failures=0;private String failure="";String status="PIANO / WAIT";
    PianoController(AutoService service,Handler handler){this.service=service;this.handler=handler;}
    boolean draining(){return busy||!holds.isEmpty()||ribbonStroke!=null;}
    void publish(Snapshot s){latest=s;}
    static Path path(float x,float y){Path p=new Path();p.moveTo(x,y);return p;}
    // A stationary continuing stroke can generate no MotionEvents and be cancelled by Android.
    // Alternate two integer endpoints, only 2 physical pixels apart, so each chunk emits a MOVE.
    static Path holdPath(float from,float to,float y){Path p=path(from,y);p.lineTo(to,y);return p;}
    private void failed(String reason,Collection<Long> attempted,long frameTime){
        android.util.Log.w("KarateAuto",reason+" frame="+frameTime+" newNotes="+attempted.size()+" holds="+holds.size());
        busy=false;holds.clear();ribbonStroke=null;long now=SystemClock.uptimeMillis();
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
    private static boolean belowRibbon(PianoDetector.Note n,PianoSpecial.Ribbon r){
        return n.top>=r.bottom-24&&n.bottom>r.bottom+35;
    }
    private static int targetY(PianoDetector.Note n,PianoSpecial.Ribbon r){
        if(r==null||!belowRibbon(n,r))return targetY(n);
        int y=Math.max(PianoDetector.LINE,n.top+12);
        if(n.kind==PianoDetector.LONG)y=Math.max(y,n.head());
        return y<=740&&y<=n.bottom-8?y:-1;
    }
    private boolean pendingBelow(Snapshot s,PianoSpecial.Ribbon r,long now){
        for(PianoDetector.Note n:s.frame.notes){
            if(!belowRibbon(n,r))continue;
            if(n.head()<PianoDetector.LINE-12||targetY(n,r)<0)continue;
            // Wait for the pressed animation / next capture before taking ownership of input.
            if(!played.contains(n.id)||now-lastLane[n.lane]<65)return true;
        }
        return false;
    }
    private static boolean aboveRibbon(PianoDetector.Note n,PianoSpecial.Ribbon r){
        return n.bottom<=r.top+35&&n.top<r.top-30;
    }
    private static boolean outsideRibbon(PianoDetector.Note n,PianoSpecial.Ribbon r){
        return belowRibbon(n,r)||aboveRibbon(n,r);
    }
    private static int transitionY(PianoDetector.Note n,PianoSpecial.Ribbon r,boolean handoff){
        if(!handoff)return targetY(n,r);
        int y=Math.max(PianoDetector.LINE,n.top+12);
        if(n.kind==PianoDetector.LONG)y=Math.max(y,n.head());
        return y<=740&&y<=n.bottom-8?y:-1;
    }
    // The safe point must be inside the tile at dispatch, not at capture time.
    // Validate the corresponding source coordinate against unbridged center pixels.
    private int safeTapY(PianoDetector.Note n,Snapshot s,PianoSpecial.Ribbon r,boolean handoff,long now,int delay){
        int nominal=transitionY(n,r,handoff);
        if(nominal<0)return -1;
        if(n.kind==PianoDetector.LONG)return nominal; // preserve the tested long-note head behavior
        long age=Math.max(0,now-s.time);
        if(age>70)return -1;
        double v=speed>0?Math.min(4.5,speed):0.7;
        int shift=(int)Math.round(v*(age+12+delay));
        int lo=Math.max(n.top+24,Math.max(8,PianoDetector.LINE-shift));
        int hi=Math.min(n.bottom-24,Math.min(792,(handoff||r!=null?740:LATE_Y)-shift));
        // Allow a late tap without choosing the leading/trailing edge.
        if(lo>hi)return -1;
        int ideal=Math.max(lo,Math.min(hi,Math.max(PianoDetector.LINE-shift,(n.top+n.bottom)/2)));
        for(int off=0;off<=hi-lo;off+=4){
            int a=ideal+off,b=ideal-off;
            if(a<=hi&&s.frame.tapAt(n,a))return a+shift;
            if(b>=lo&&s.frame.tapAt(n,b))return b+shift;
        }
        return -1;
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
    private void specialGesture(GestureDescription g,String phase,long frameTime,Runnable completed){
        busy=true;
        try{
            if(!service.dispatchGesture(g,new AccessibilityService.GestureResultCallback(){
                @Override public void onCompleted(GestureDescription ignored){busy=false;failure="";completed.run();}
                @Override public void onCancelled(GestureDescription ignored){failed("GESTURE CANCELLED / "+phase,Collections.emptyList(),frameTime);}
            },handler))failed("GESTURE REJECTED / "+phase,Collections.emptyList(),frameTime);
        }catch(RuntimeException e){failed("GESTURE ERROR / "+phase,Collections.emptyList(),frameTime);}
    }
    // Append the slide pointer to the SAME Android gesture as ordinary held notes.
    // Returning a count rather than dispatching here prevents exclusive ownership of input.
    private int appendRibbon(GestureDescription.Builder builder,boolean fresh,Snapshot s,AutoService.Region region,long now){
        PianoSpecial.Ribbon r=fresh?s.frame.special.ribbon:null;
        if(r!=null&&s.time!=ribbonTime){
            ribbonVelocity=PianoSpecial.ribbonSpeed(lastRibbon,r,s.time-ribbonTime,ribbonVelocity);
            lastRibbon=r;ribbonTime=s.time;ribbonSeen=now;
        }
        boolean starting=ribbonStroke==null;
        if(starting){
            // A remnant already below the midpoint is not a new slide.
            if(r==null||r.top>PianoDetector.LINE+12||r.bottom<PianoDetector.LINE||pendingBelow(s,r,now)
                    ||!holds.isEmpty()||now-ribbonEnded<120)return 0;
            ribbonAnchor=Math.max(PianoDetector.LINE,Math.min(680,r.bottom-14));
            if(!r.crosses(ribbonAnchor))return 0;
        }
        if(region==null)return 0;
        int y=ribbonAnchor;
        boolean keep=fresh&&r!=null&&r.bottom>=y-12&&r.top<=y+12;
        int target=r==null?-1:r.near(y-(int)Math.round(ribbonVelocity*8));
        if(target<0&&r!=null)target=r.near(y);
        if(target<0)keep=false;
        if(starting&&!keep)return 0;
        float tx=target<0?ribbonX:Math.round(region.left+region.width*target/400f);
        float ty=Math.round(region.top+region.height*y/800f);
        if(service.panelOver(tx,ty))keep=false;
        if(starting){
            if(!keep||!presses.acquire(now))return 0;
            ribbonY=ty;
            float end=tx+(tx+2<region.left+region.width?2:-2);
            ribbonStroke=new GestureDescription.StrokeDescription(holdPath(tx,end,ty),0,CHUNK,true);
            ribbonX=end;
            builder.addStroke(ribbonStroke);
        }else{
            if(!keep){tx=ribbonX;ty=ribbonY;}
            if(tx==ribbonX)tx+=tx+2<region.left+region.width?2:-2;
            Path p=path(ribbonX,ribbonY);p.lineTo(tx,ty);
            GestureDescription.StrokeDescription next=ribbonStroke.continueStroke(p,0,keep?CHUNK:8,keep);
            builder.addStroke(next);
            ribbonStroke=keep?next:null;ribbonX=tx;ribbonY=ty;
            if(!keep)ribbonEnded=now;
        }
        return 1;
    }
    private boolean playBig(Snapshot s,AutoService.Region region,long now){
        PianoSpecial.Big b=s.frame.special.big;
        if(b==null){
            if(s.time!=bigFrame){bigFrame=s.time;bigMissing++;}
            if(bigMissing>=3){bigRemaining=-1;bigLeft=-1;}
            return false;
        }
        boolean same=bigLeft==b.left&&Math.abs(bigTop-b.top)<160&&bigMissing<3;
        if(!same&&b.count<0)return false;
        if(!same){bigRemaining=-1;bigLeft=b.left;bigMissing=0;}
        if(s.time!=bigFrame){
            bigFrame=s.time;bigMissing=0;bigTop=b.top;
            if(b.count>=0&&(!same||bigRemaining<0||b.count<=bigRemaining+1))bigRemaining=b.count;
        }
        if(!b.ready()||bigRemaining<=0)return false;
        status="PIANO / REPEAT "+bigRemaining+" · "+presses.count(now)+"/"+PianoRateLimiter.LIMIT;
        if(now-bigLast<50||presses.count(now)>=PianoRateLimiter.LIMIT)return true;
        int y=Math.max(PianoDetector.LINE,b.top+30);
        if(y>b.bottom-12)y=b.bottom-12;
        float tx=Math.round(region.left+region.width*(b.left+100)/400f);
        float ty=Math.round(region.top+region.height*y/800f);
        if(service.panelOver(tx,ty)||!presses.acquire(now))return true;
        bigLast=now;
        specialGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path(tx,ty),0,8)).build(),"REPEAT",s.time,()->{if(bigRemaining>0)bigRemaining--;});
        return true;
    }
    void pump(boolean active,AutoService.Region region,long epoch,boolean allowed){
        long now=SystemClock.uptimeMillis();Snapshot s=latest;
        if(active&&allowed&&s!=null&&s.session==epoch)observe(s);
        if(busy)return;
        boolean fresh=active&&allowed&&s!=null&&s.session==epoch&&s.region==region&&now-s.time<=MAX_AGE&&s.frame.hud;
        if(session!=epoch&&holds.isEmpty()&&ribbonStroke==null){session=epoch;played.clear();Arrays.fill(lastLane,-10000);if(active){failure="";failures=0;retryAt=0;failedFrame=-1;bigRemaining=-1;bigLeft=-1;bigMissing=0;bigFrame=-1;lastRibbon=null;ribbonTime=-1;ribbonVelocity=0;ribbonEnded=-10000;lastTapFrame=-1;lastTapComplete=-1;}}
        if(now<retryAt&&holds.isEmpty()&&ribbonStroke==null)return;
        if(s!=null&&s.time<=failedFrame&&holds.isEmpty()&&ribbonStroke==null)return;
        if(fresh&&holds.isEmpty()&&ribbonStroke==null&&s.frame.special.ribbon==null&&playBig(s,region,now))return;
        List<Long> attempted=new ArrayList<>();
        presses.count(now);
        try {
        GestureDescription.Builder builder=new GestureDescription.Builder();int strokes=0;Set<Integer> blocked=new HashSet<>();
        final boolean wasSliding=ribbonStroke!=null;
        final boolean joining=!holds.isEmpty()||wasSliding;
        int slideStrokes=appendRibbon(builder,fresh&&session==epoch,s,region,now);
        strokes+=slideStrokes;
        final boolean handoff=wasSliding||ribbonStroke!=null||now-ribbonEnded<250;
        // Android's continuation validator counts every point at t=0, including new pointers.
        // The first step must therefore contain ONLY the previously held pointers.
        // New DOWN events begin at a separate key time; all surviving holds end at CHUNK.
        final int startDelay=wasSliding&&ribbonStroke==null?10:(joining||slideStrokes>0?JOIN_DELAY:0);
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
        if(fresh&&session==epoch&&s.time>lastTapFrame&&s.time>=lastTapComplete){
            PianoSpecial.Ribbon r=s.frame.special.ribbon;
            PianoSpecial.Big b=s.frame.special.big;
            List<PianoDetector.Note> candidates=new ArrayList<>();
            for(PianoDetector.Note n:s.frame.notes){
                if(played.contains(n.id))continue;
                if(r!=null&&!(handoff?outsideRibbon(n,r):belowRibbon(n,r)))continue;
                if(b!=null&&(b.count>=0||(bigLeft==b.left&&bigRemaining>=0))&&n.lane*100>=b.left&&n.lane*100<b.left+200&&n.bottom>b.top&&n.top<b.bottom)continue;
                // Hit when the note's center (or the long note's head) reaches the screen midpoint.
                if(n.head()<PianoDetector.LINE-12||transitionY(n,r,handoff)<0)continue;
                candidates.add(n);
            }
            candidates.sort((first,second)->Integer.compare(second.head(),first.head()));
            // Finish the earliest row first, including its second lane; never tap the row above it in this batch.
            if(!candidates.isEmpty()&&candidates.get(0).kind!=PianoDetector.LONG){
                int head=candidates.get(0).head();
                candidates.removeIf(n->n.head()<head-65);
            }
            final boolean sequential=strokes==0&&candidates.size()>1&&candidates.stream().allMatch(n->n.kind!=PianoDetector.LONG);
            int tapIndex=0;
            for(PianoDetector.Note n:candidates){
                if(presses.count(now)>=PianoRateLimiter.LIMIT||blocked.contains(n.lane)||now-lastLane[n.lane]<LANE_GAP)continue;
                int delay=sequential?tapIndex*10:startDelay;
                int y=safeTapY(n,s,r,handoff,now,delay);
                if(y<0)continue;
                float x=Math.round(region.left+region.width*(n.lane+.5f)/4f),sy=Math.round(region.top+region.height*y/800f);
                // Never place a new pointer on top of the moving slide pointer.
                if(ribbonStroke!=null&&Math.abs(x-ribbonX)<region.width*.10f&&Math.abs(sy-ribbonY)<region.height*.045f)continue;
                if(service.panelOver(x,sy)||!presses.acquire(now))continue;
                boolean hold=n.kind==PianoDetector.LONG;
                long duration=hold?holdDuration(n,y,now-s.time):-1;
                boolean timed=hold&&strokes==0&&!handoff&&candidates.size()==1&&canTimeHold(n,s,duration);
                boolean continuing=hold&&!timed;
                GestureDescription.StrokeDescription stroke=new GestureDescription.StrokeDescription(continuing?holdPath(x,x+2,sy):path(x,sy),delay,timed?duration:hold?CHUNK-delay:8,continuing);
                builder.addStroke(stroke);strokes++;blocked.add(n.lane);played.add(n.id);attempted.add(n.id);lastLane[n.lane]=now+delay;tapIndex++;
                if(continuing)holds.put(n.lane,new Hold(n.lane,y,x,sy,now+startDelay,duration>0?now+startDelay+duration:-1,stroke));
                if(timed)break;
            }
        }
        status=!active?(failure.isEmpty()?"PIANO / OFF":failure):!allowed?"APP WAIT":!fresh?"PIANO / HUD OR FRAME WAIT":"PIANO / "+presses.count(now)+"/"+PianoRateLimiter.LIMIT+" · HOLD "+holds.size()+(ribbonStroke!=null?" · SLIDE":now-ribbonEnded<250?" · HANDOFF":"")+(failure.isEmpty()?"":" · RETRY "+failures);
        if(strokes==0)return;
        busy=true;
        final long frameTime=s==null?-1:s.time;
        if(!attempted.isEmpty())lastTapFrame=frameTime;
        final String phase=slideStrokes>0?(attempted.isEmpty()?"SLIDE":"SLIDE JOIN"):joining?(attempted.isEmpty()?"CONTINUE":"JOIN"):holds.isEmpty()?(attempted.size()>1?"DOUBLE":"TAP/TIMED"):"START HOLD";
        try{
            boolean sent=service.dispatchGesture(builder.build(),new AccessibilityService.GestureResultCallback(){
                @Override public void onCompleted(GestureDescription g){busy=false;failure="";if(!attempted.isEmpty())lastTapComplete=SystemClock.uptimeMillis();}
                @Override public void onCancelled(GestureDescription g){failed("GESTURE CANCELLED / "+phase,attempted,frameTime);}
            },handler);
            if(!sent)failed("GESTURE REJECTED / "+phase,attempted,frameTime);
        }catch(RuntimeException e){android.util.Log.w("KarateAuto","Piano gesture failed",e);failed("GESTURE ERROR",attempted,frameTime);}
        } catch(RuntimeException e){android.util.Log.w("KarateAuto","Piano gesture construction failed",e);failed("GESTURE BUILD ERROR",attempted,s==null?-1:s.time);}
    }
}
