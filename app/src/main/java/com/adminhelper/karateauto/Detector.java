package com.adminhelper.karateauto;
/** Reads only the calibrated game canvas, in its original 400x720 coordinate system. */
public final class Detector {
    public interface Pixels { int rgb(int x,int y); }
    public static final int WAIT=0, LEFT=-1, RIGHT=1;
    static int dist(int rgb,int r,int g,int b){return Math.abs((rgb>>16&255)-r)+Math.abs((rgb>>8&255)-g)+Math.abs((rgb&255)-b);}
    static boolean wood(int p){return Math.min(dist(p,189,113,50),Math.min(dist(p,204,132,62),dist(p,172,100,44)))<55;}
    static boolean metal(int p){return Math.min(dist(p,173,176,190),Math.min(dist(p,151,149,168),dist(p,134,130,150)))<43;}
    static boolean trunk(int p){return dist(p,189,113,50)<57 || dist(p,211,140,67)<52;}
    static boolean game(Pixels f){int valid=0,total=0;for(int y=110;y<390;y+=31)for(int x=190;x<=209;x+=9){total++;if(trunk(f.rgb(x,y)))valid++;}return valid>=total*.54;}
    // A branch has a bright top and a darker bottom. Looking at its stripe, not just its hue,
    // prevents the temple, sky, floating text, and lanterns from being interpreted as branches.
    static int score(Pixels f,int side,int y){int n=0;for(int k=0;k<6;k++){int x=side<0?133+k*5:242+k*5;int a=f.rgb(x,y+2),b=f.rgb(x,y+6),c=f.rgb(x,y+9),d=f.rgb(x,y-4);boolean w=dist(a,222,164,96)<85&&wood(b)&&wood(c);boolean m=dist(a,199,199,211)<78&&metal(b)&&metal(c);int contrast=dist(d,(a>>16)&255,(a>>8)&255,a&255);if((w||m)&&contrast>33)n++;}return n;}
    static int branch(Pixels f,int nominal){int l=0,r=0;for(int y=nominal-57;y<=nominal+3;y++){l=Math.max(l,score(f,-1,y));r=Math.max(r,score(f,1,y));}if(l>=4&&r>=4)return 2;if(l>=4)return -1;if(r>=4)return 1;return 0;}
    public static int decide(Pixels f,int previous){if(!game(f))return WAIT;int d=branch(f,422);if(d==2)return WAIT;if(d!=0)return -d;int next=branch(f,302);if(next==2)return WAIT;if(next!=0)return next;return previous==LEFT?LEFT:RIGHT;}
}
