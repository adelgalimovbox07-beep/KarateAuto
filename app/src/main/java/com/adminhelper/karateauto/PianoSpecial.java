package com.adminhelper.karateauto;

import java.util.Arrays;

/** Special-note recognition at the same normalized 400 x 800 resolution as PianoDetector. */
final class PianoSpecial {
    static final int W=400,H=800;
    static final class Big {
        final int left,top,bottom,count;
        Big(int left,int top,int bottom,int count){this.left=left;this.top=top;this.bottom=bottom;this.count=count;}
        boolean ready(){return top<620&&bottom>=PianoDetector.LINE;}
    }
    static final class Ribbon {
        final int top,bottom; final int[] center;
        Ribbon(int top,int bottom,int[] center){this.top=top;this.bottom=bottom;this.center=center;}
        boolean crosses(int y){return top<=y&&bottom>=y&&center[y]>=0;}
        int xAt(int y){return y>=0&&y<H?center[y]:-1;}
        int near(int y){for(int d=0;d<=16;d++){int x=xAt(y-d);if(x>=0)return x;x=xAt(y+d);if(x>=0)return x;}return -1;}
    }
    static final class Reading {
        final Big big;final Ribbon ribbon;
        Reading(Big b,Ribbon r){big=b;ribbon=r;}
    }
    static final Reading EMPTY=new Reading(null,null);
    // 10 x 16 bitmaps from the counter glyphs in the supplied gameplay recording.
    private static final String[] DIGIT_HEX={
        "fc,1fe,187,387,387,387,387,387,387,383,383,387,387,1cf,1fe,78",
        "78,7e,7f,70,70,70,70,70,70,70,70,70,70,70,3ff,3ff",
        "1fc,1fe,387,387,380,380,1c0,1e0,f8,3c,1e,e,7,7,3ff,3ff",
        "fc,1fe,387,387,380,380,1c0,f8,1f8,380,380,380,387,387,1ff,fc",
        "70,70,38,38,18,1c,1cc,1cc,1ce,1ce,1c7,3ff,3ff,1c0,1c0,1c0",
        "1fe,1fe,e,6,6,6,fe,3ff,380,380,380,383,387,387,1fe,7c",
        "f8,1fe,38e,187,7,7,1f7,1ff,38f,387,387,387,387,38f,1fe,fc",
        "3ff,3ff,387,3c7,1c0,1c0,e0,e0,f0,70,70,78,38,38,3c,1c",
        "7c,fe,1c6,187,187,186,1ce,fc,1ce,187,383,383,387,387,1fe,fc",
        "fc,1fe,187,383,383,383,383,387,3ff,3fe,380,380,382,187,1fe,fc"
    };
    private static final int[][] DIGITS=new int[10][16];
    static {for(int d=0;d<10;d++){String[] a=DIGIT_HEX[d].split(",");for(int y=0;y<16;y++)DIGITS[d][y]=Integer.parseInt(a[y],16);}}
    static boolean dark(int p){return PianoDetector.r(p)<75&&PianoDetector.g(p)<75&&PianoDetector.b(p)<75;}
    static boolean white(int p){return PianoDetector.r(p)>205&&PianoDetector.g(p)>205&&PianoDetector.b(p)>205;}
    static boolean ribbonColor(int p){
        int r=PianoDetector.r(p),g=PianoDetector.g(p),b=PianoDetector.b(p);
        return (r>=210&&r-g>=35&&r-b>=60&&b<=175)||(r>=230&&g>=135&&b<=115&&r-b>=125);
    }
    static Reading analyze(PianoDetector.Pixels f){return new Reading(big(f),ribbon(f));}
    static Big big(PianoDetector.Pixels f){
        Big unknown=null;
        for(int lane=0;lane<3;lane++){
            int left=lane*100;
            // A repeat tile spans two lanes and roughly two rows. Ripple effects may obscure its interior.
            int run=0;
            for(int y=100;y<620;y++){
                int black=0;for(int x=left+8;x<left+194;x+=15)if(dark(f.rgb(x,y)))black++;
                if(black>=11){run++;if(run!=30)continue;}else{run=0;continue;}
                int top=y-29,lo=top+135,hi=Math.min(H,top+290);
                if(hi-lo<70)continue;
                int good=0,total=0;for(int j=lo;j<hi;j+=4)for(int x:new int[]{left+5,left+10,left+190,left+195}){total++;if(dark(f.rgb(x,j)))good++;}
                if(good<total*.66)continue;
                int count=counter(f,left,top);
                Big candidate=new Big(left,top,Math.min(H-1,top+400),count);
                if(count>=0)return candidate;
                if(unknown==null)unknown=candidate;
            }
        }
        return unknown;
    }
    static int counter(PianoDetector.Pixels f,int left,int top){
        int x0=left+40,x1=left+160,y0=top+55,y1=Math.min(H,top+130);
        if(y1-y0<35)return -1;
        boolean[][] m=new boolean[y1-y0][x1-x0];int[] proj=new int[x1-x0];
        for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++)if(white(f.rgb(x,y))){m[y-y0][x-x0]=true;proj[x-x0]++;}
        int value=0,n=0;
        for(int x=0;x<proj.length;){
            if(proj[x]<4){x++;continue;}
            int a=x;while(x<proj.length&&proj[x]>=4)x++;int b=x;
            if(b-a<7)continue;if(b-a>34||n>=3)return -1;
            int t=m.length,bot=-1;for(int y=0;y<m.length;y++){int k=0;for(int j=a;j<b;j++)if(m[y][j])k++;if(k>=2){t=Math.min(t,y);bot=y;}}
            int h=bot-t+1;if(h<26||h>55) return -1;
            int[] rows=new int[16];
            for(int yy=0;yy<16;yy++)for(int xx=0;xx<10;xx++){
                int sy0=t+yy*h/16,sy1=t+Math.max(yy*h/16+1,(yy+1)*h/16);
                int sx0=a+xx*(b-a)/10,sx1=a+Math.max(xx*(b-a)/10+1,(xx+1)*(b-a)/10);
                int hit=0,all=0;for(int sy=sy0;sy<sy1;sy++)for(int sx=sx0;sx<sx1;sx++){all++;if(m[sy][sx])hit++;}
                if(hit>=all*.40)rows[yy]|=1<<xx;
            }
            int best=-1,dist=161,second=161;
            for(int d=0;d<10;d++){int err=0;for(int yy=0;yy<16;yy++)err+=Integer.bitCount(rows[yy]^DIGITS[d][yy]);if(err<dist){second=dist;dist=err;best=d;}else second=Math.min(second,err);}
            if(dist>40||second-dist<4)return -1;
            value=value*10+best;n++;
        }
        return n==0?-1:value;
    }
    static Ribbon ribbon(PianoDetector.Pixels f){
        int[] raw=new int[H];Arrays.fill(raw,-1);
        // Broad red/orange/yellow diagonal band, not narrow particles or the red score text.
        for(int y=0;y<H;y+=4){
            int first=-1,last=-1,hit=0,best=0,center=-1;
            for(int x=0;x<W;x+=2){
                if(ribbonColor(f.rgb(x,y))){if(first<0)first=x;last=x;hit++;}
                else if(first>=0&&x-last>10){if(hit>best&&last-first<=150){best=hit;center=(first+last)/2;}first=-1;hit=0;}
            }
            if(first>=0&&hit>best&&last-first<=150){best=hit;center=(first+last)/2;}
            if(best>=14&&best<=70)raw[y]=center;
        }
        // Fill short holes (white guide arrows, touch effect) and find the longest coherent diagonal.
        for(int y=0;y<H;y+=4)if(raw[y]>=0){
            int next=y+4;while(next<H&&raw[next]<0&&next-y<=16)next+=4;
            if(next<H&&next-y<=16&&Math.abs(raw[next]-raw[y])<=2*(next-y)+12)
                for(int j=y+1;j<next;j++)raw[j]=raw[y]+(raw[next]-raw[y])*(j-y)/(next-y);
        }
        int bestA=-1,bestB=-1;
        for(int y=0;y<H;){
            if(raw[y]<0){y++;continue;}int a=y,min=raw[y],max=min,sloped=0;
            while(y+1<H&&raw[y+1]>=0&&Math.abs(raw[y+1]-raw[y])<=12){y++;min=Math.min(min,raw[y]);max=Math.max(max,raw[y]);if(y>=a+12&&Math.abs(raw[y]-raw[y-12])>=5&&Math.abs(raw[y]-raw[y-12])<=28)sloped++;}
            if(y-a>=90&&max-min>=55&&sloped>=35&&(bestA<0||y-a>bestB-bestA)){bestA=a;bestB=y;}y++;
        }
        return bestA<0?null:new Ribbon(bestA,bestB,raw);
    }
    /** Estimate vertical scroll by comparing the band centerlines in adjacent frames. */
    static double ribbonSpeed(Ribbon old,Ribbon cur,long dt,double fallback){
        if(old==null||cur==null||dt<6||dt>120)return fallback;
        int best=-1;double err=Double.MAX_VALUE;
        for(int dy=0;dy<=Math.min(180,dt*4+8);dy+=2){
            int n=0;double sum=0;
            for(int y=80;y<760;y+=12){int x=cur.xAt(y),p=old.xAt(y-dy);if(x<0||p<0)continue;sum+=Math.abs(x-p);n++;}
            if(n<9)continue;double e=sum/n;
            if(e<err){err=e;best=dy;}
        }
        if(best<0||err>22)return fallback;
        return Math.max(0,Math.min(4,best/(double)dt));
    }
}
