package com.adminhelper.karateauto;

import java.util.*;

/** Pixel-only detector. All coordinates are normalized to 400 x 800. */
public final class PianoDetector {
    public static final int W=400,H=800,ROW=200,LINE=400;
    private static final int[] OFFSETS={10,16,84,90};
    public static final int BLACK=1,LONG=2,GOLD=3;
    public interface Pixels { int rgb(int x,int y); }
    public static final class Note {
        public final int lane,kind,top,bottom; public long id;
        Note(int lane,int kind,int top,int bottom){this.lane=lane;this.kind=kind;this.top=top;this.bottom=bottom;}
        public int head(){return kind==LONG?bottom-75:(top+bottom)/2;}
    }
    public static final class Frame {
        public final boolean hud; public final List<Note> notes; final boolean[][] blue; final PianoSpecial.Reading special; final int[][] tapRows;
        Frame(boolean hud,List<Note> notes,boolean[][] blue){this(hud,notes,blue,PianoSpecial.EMPTY);}
        Frame(boolean hud,List<Note> notes,boolean[][] blue,PianoSpecial.Reading special){this(hud,notes,blue,special,null);}
        Frame(boolean hud,List<Note> notes,boolean[][] blue,PianoSpecial.Reading special,int[][] tapRows){this.hud=hud;this.notes=notes;this.blue=blue;this.special=special;this.tapRows=tapRows;}
        // Independent, unbridged pixel evidence near the actual touch point.
        boolean tapAt(Note n,int y){
            if(tapRows==null||y<8||y>=H-8)return false;
            int hits=0;for(int j=y-6;j<=y+6;j+=3){int k=tapRows[n.lane][j];if(k==n.kind||(n.kind==LONG&&k==BLACK))hits++;}
            return hits>=3;
        }
        public boolean blueAt(int lane,int y){return y>=0&&y<H&&blue[lane][y];}
    }
    static int r(int p){return p>>16&255;} static int g(int p){return p>>8&255;} static int b(int p){return p&255;}
    static boolean black(int p){return r(p)<32&&g(p)<34&&b(p)<45;}
    static boolean gradient(int p){return r(p)<90&&g(p)>r(p)+8&&b(p)>g(p)+10&&b(p)>40;}
    static boolean blue(int p){return gradient(p)||(r(p)<128&&g(p)>105&&b(p)>190&&b(p)-g(p)>30);}
    static boolean gold(int p){return r(p)>238&&g(p)>135&&g(p)<234&&b(p)<95&&r(p)-b(p)>140;}
    static boolean white(int p){return r(p)>212&&g(p)>212&&b(p)>212;}
    static int countWhite(Pixels f,int x,int y){int n=0;for(int j=-4;j<=4;j+=2)for(int i=-1;i<=1;i++)if(white(f.rgb(x+i,y+j)))n++;return n;}
    // The pause glyph is fixed relative to the four-column playing field in the supplied video.
    static boolean hud(Pixels f){
        for(int cy=30;cy<=110;cy+=2)for(int cx=19;cx<=47;cx++){
            for(int d=4;d<=7;d++)if(countWhite(f,cx-d,cy)>=8&&countWhite(f,cx+d,cy)>=8&&countWhite(f,cx,cy)<=4)return true;
        }return false;
    }
    public static Frame analyze(Pixels f){
        boolean ok=hud(f); List<Note> out=new ArrayList<>(); boolean[][] blues=new boolean[4][H];
        if(!ok)return new Frame(false,out,blues);
        PianoSpecial.Reading special=PianoSpecial.analyze(f);
        boolean[][] goldRows=new boolean[4][H]; int[][] goldColor=new int[4][H];int[][] tapRows=new int[4][H];
        for(int lane=0;lane<4;lane++){
            int[] k=new int[H];int[] gy=new int[H];
            for(int y=0;y<H;y++){
                int dark=0,grad=0,blu=0,au=0,bs=0;
                for(int off:OFFSETS){
                    int p=f.rgb(lane*100+off,y);if(black(p))dark++;if(gradient(p))grad++;if(blue(p))blu++;if(gold(p))au++;bs+=b(p);
                }
                gy[y]=bs/4;goldRows[lane][y]=au>=3;goldColor[lane][y]=gy[y];blues[lane][y]=blu>=3;
                k[y]=au>=3?GOLD:dark>=3?BLACK:grad>=3?LONG:0;
                int td=0,tg=0,tl=0;for(int x=lane*100+30;x<=lane*100+70;x+=10){int q=f.rgb(x,y);if(black(q))td++;if(gold(q))tg++;if(gradient(q))tl++;}
                tapRows[lane][y]=td>=3?BLACK:tg>=3?GOLD:tl>=3?LONG:0;
            }
            // Bridge small holes due to particles and the HUD, but not gaps between notes.
            for(int y=1;y<H-1;y++)if(k[y]==0){int end=y;while(end<H&&k[end]==0&&end-y<=10)end++;if(end<H&&end-y<=10&&k[y-1]==k[end])Arrays.fill(k,y,end,k[end]);}
            for(int y=0;y<H;){
                if(k[y]==0){y++;continue;}
                int start=y,kind=k[y],dark=0,grad=0;
                if(kind==GOLD){
                    y++;while(y<H&&k[y]==GOLD){
                        // A new gold tile begins with a bright gradient after the orange tail.
                        if(y-start>ROW*.72&&y>=3&&y+3<H&&gy[y+3]-gy[y-3]>35)break;
                        y++;
                    }
                    addSingles(out,lane,GOLD,start,y);
                }else{
                    while(y<H&&(k[y]==BLACK||k[y]==LONG)){
                        if(k[y]==BLACK)dark++;else grad++;
                        y++;
                    }
                    // A long note has an unpressed black foot and blue gradient above it.
                    // The all-blue pressed animation is not a new note.
                    if(dark>=18&&grad>=13){if(y-start>=55)out.add(new Note(lane,LONG,start,y));}
                    else if(dark>=35){addSingles(out,lane,BLACK,start,y);}
                }
            }
        }
        // All gold rows share a phase. Recover it from tile edges, then classify entire cells.
        int[] votes=new int[ROW];int totalGold=0;
        for(int lane=0;lane<4;lane++)for(int y=110;y<H-14;y++){
            if(goldRows[lane][y])totalGold++;
            int before=0,after=0;for(int d=2;d<=12;d+=2){if(goldRows[lane][y-d])before++;if(goldRows[lane][y+d])after++;}
            if((before>=5&&after<=1)||(after>=5&&before<=1)){
                int p=Math.floorMod(y,ROW);votes[p]+=2;
            }else if(before>=5&&after>=5&&goldColor[lane][y+3]-goldColor[lane][y-3]>35){votes[Math.floorMod(y,ROW)]++;}
        }
        if(totalGold>55){
            int phase=-1,best=0;
            for(int p=0;p<ROW;p++){int score=0;for(int d=-5;d<=5;d++)score+=votes[Math.floorMod(p+d,ROW)]*(6-Math.abs(d));if(score>best){best=score;phase=p;}}
            if(phase>=0){out.removeIf(n->n.kind==GOLD);
                for(int lane=0;lane<4;lane++)for(int t=phase-ROW;t<H;t+=ROW){
                    int bot=t+ROW,lo=Math.max(110,t+10),hi=Math.min(H,bot-10);if(hi-lo<55)continue;
                    int hit=0;for(int y=lo;y<hi;y++)if(goldRows[lane][y])hit++;
                    if(hit>=(hi-lo)*.62)out.add(new Note(lane,GOLD,t,bot));
                }
            }
        }
        out.removeIf(n->n.bottom<120||n.top>(special.ribbon==null?650:730)||n.bottom-n.top<50);
        // A visible ribbon is not yet an active slide. Preserve black notes below it.
        if(special.ribbon!=null){PianoSpecial.Ribbon r=special.ribbon;
            out.removeIf(n->n.kind==GOLD&&n.top<r.bottom&&n.bottom>r.top&&overlapsRibbon(n,r));
        }
        if(special.big!=null&&special.big.count>=0){PianoSpecial.Big big=special.big;out.removeIf(n->n.lane*100>=big.left&&n.lane*100<big.left+200&&n.bottom>big.top&&n.top<big.bottom);}
        return new Frame(true,out,blues,special,tapRows);
    }
    private static boolean overlapsRibbon(Note n,PianoSpecial.Ribbon r){
        int samples=0,hit=0;for(int y=Math.max(0,n.top);y<Math.min(H,n.bottom);y+=8){samples++;int x=r.xAt(y);if(x>=0&&Math.abs(x-(n.lane*100+50))<=80)hit++;}
        return samples>0&&hit*3>=samples;
    }
    static void addSingles(List<Note> out,int lane,int kind,int top,int bottom){
        // Adjacent same-color notes can touch; their standard height is one fourth of the field.
        int height=bottom-top;
        if(height<45)return;
        while(bottom-top>ROW*1.50){out.add(new Note(lane,kind,bottom-ROW,bottom));bottom-=ROW;}
        if(bottom-top>=45)out.add(new Note(lane,kind,top,bottom));
    }
    /** Assign persistent identities as the tiles travel downward. One instance per calibration. */
    public static final class Tracker {
        private List<Note> prev=Collections.emptyList();private long next=1,at;
        public void update(Frame f,long now){
            if(!f.hud){prev=Collections.emptyList();at=now;return;}
            long dt=now-at; Set<Long> used=new HashSet<>();
            for(Note n:f.notes){Note best=null;double cost=Double.MAX_VALUE;
                if(dt>=0&&dt<160)for(Note old:prev){if(old.lane!=n.lane||old.kind!=n.kind||used.contains(old.id))continue;
                    int delta=n.bottom-old.bottom;if(delta< -13||delta>Math.min(145,dt*4+20))continue;
                    double c=Math.abs(delta)+.15*Math.abs(n.top-old.top);if(c<cost){best=old;cost=c;}}
                if(best==null)n.id=next++;else{n.id=best.id;used.add(best.id);}
            }prev=f.notes;at=now;
        }
    }
}
