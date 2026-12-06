package com.adminhelper.karateauto;
import java.util.ArrayList;
import java.util.List;
/** Screen-only detector for AdminHelper Karate 1.5 (logical canvas 400 x 720). */
public final class Detector {
 public interface Pixels { int rgb(int x,int y); }
 public static final int WAIT=0, LEFT=-1, RIGHT=1;
 public static final class Reading {
  public final int side,branch,phase,kind,hp; public final long countKey; public final String reason; final long[] mark; final int ink;
  Reading(int side,int branch,int phase,int kind,int hp,long countKey,String reason,long[] mark,int ink){this.side=side;this.branch=branch;this.phase=phase;this.kind=kind;this.hp=hp;this.countKey=countKey;this.reason=reason;this.mark=mark;this.ink=ink;}
  public int countDifference(Reading other){if(mark==null||other==null||other.mark==null)return Integer.MAX_VALUE;int n=0;for(int i=0;i<mark.length;i++)n+=Long.bitCount(mark[i]^other.mark[i]);return n;}
  public boolean sameCount(Reading other){return other!=null&&countDifference(other)<=Math.max(6,Math.min(ink,other.ink)/12);}
 }
 static Reading waitFor(String why){return new Reading(WAIT,0,-1,0,0,0,why,null,0);}
 static int dist(int p,int r,int g,int b){return Math.abs((p>>16&255)-r)+Math.abs((p>>8&255)-g)+Math.abs((p&255)-b);}
 static boolean wood(int p){return Math.min(dist(p,189,113,50),Math.min(dist(p,204,132,62),dist(p,172,100,44)))<48;}
 static boolean metal(int p){return Math.min(dist(p,173,176,190),Math.min(dist(p,151,149,168),dist(p,134,130,150)))<36;}
 static boolean trunk(int p){return dist(p,189,113,50)<49||dist(p,211,140,67)<48;}
 static boolean light(int p){return (p>>16&255)>224&&(p>>8&255)>215&&(p&255)>145;}
 static boolean red(int p){return dist(p,228,47,59)<43;}
 static int[] disk(Pixels f,int lo,int hi){int x0=400,x1=-1,y0=720,y1=-1,n=0;for(int y=0;y<90;y++)for(int x=lo;x<=hi;x++){if(dist(f.rgb(x,y),228,47,59)<=15){x0=Math.min(x0,x);x1=Math.max(x1,x);y0=Math.min(y0,y);y1=Math.max(y1,y);n++;}}if(n<65||x1-x0<15||x1-x0>48||y1-y0<15||y1-y0>48)return null;return new int[]{x0,x1,y0,y1};}
 static Pixels align(Pixels f){int[] l=disk(f,0,69),r=disk(f,330,399);if(l==null||r==null)return null;double lx=(l[0]+l[1])/2.,rx=(r[0]+r[1])/2.,cy=(l[2]+l[3]+r[2]+r[3])/4.;double sx=(rx-lx)/350.,ox=lx-25*sx;if(sx<.83||sx>1.14||Math.abs(ox)>28)return null;int end=-1,run=0;for(int y=300;y<700;y++){int n=0;for(int x=187;x<=213;x+=5){if(trunk(f.rgb(Math.max(0,Math.min(399,(int)Math.round(ox+x*sx))),y)))n++;}if(n>=4){run++;if(run>=4)end=y;}else run=0;}if(end<365)return null;double sy=(end-cy)/482.,oy=cy-27*sy;if(sy<.73||sy>1.37||Math.abs(oy)>55)return null;return (x,y)->f.rgb(Math.max(0,Math.min(399,(int)Math.round(ox+x*sx))),Math.max(0,Math.min(719,(int)Math.round(oy+y*sy))));}
 static boolean game(Pixels f){
  // Both red HUD discs and the bottom of the trunk must agree with the calibration.
  int l=0,r=0;for(int y=15;y<=39;y+=3)for(int x=-11;x<=11;x+=3){if(red(f.rgb(25+x,y)))l++;if(red(f.rgb(375+x,y)))r++;}
  if(l<16||r<16)return false;
  int valid=0,total=0,edge=0;for(int y=108;y<498;y+=11){for(int x=186;x<=213;x+=9){total++;if(trunk(f.rgb(x,y)))valid++;}if(trunk(f.rgb(198,y)))edge++;}
  int floor=0,out=0;for(int x=186;x<=213;x+=4){if(trunk(f.rgb(x,503)))floor++;if(trunk(f.rgb(x,526)))out++;}
  return valid>=total*.42&&edge>=10&&floor>=4&&out<=1;
 }
 static int score(Pixels f,int side,int y){int n=0;for(int k=0;k<7;k++){int x=side<0?135+k*5:235+k*5;int a=f.rgb(x,y+2),aa=f.rgb(x,y+3),b=f.rgb(x,y+6),c=f.rgb(x,y+9),d=f.rgb(x,y-4);boolean w=Math.min(dist(a,224,165,96),dist(aa,224,165,96))<68&&wood(b)&&wood(c);boolean m=Math.min(dist(a,201,202,212),dist(aa,201,202,212))<60&&metal(b)&&metal(c);int contrast=dist(d,(a>>16)&255,(a>>8)&255,a&255);if((w||m)&&contrast>27)n++;}return n;}
 static final class Stripe {int y,side,score;Stripe(int y,int side,int score){this.y=y;this.side=side;this.score=score;}}
 static List<Stripe> scan(Pixels f,int side){List<Stripe> hits=new ArrayList<>();for(int y=105;y<=430;y++){int v=score(f,side,y);if(v<4)continue;Stripe prev=hits.isEmpty()?null:hits.get(hits.size()-1);if(prev!=null&&y-prev.y<=9){if(v>prev.score){prev.y=y;prev.score=v;}}else hits.add(new Stripe(y,side,v));}return hits;}
 static int circular(int a,int b){int d=Math.abs(a-b);return Math.min(d,120-d);}
 static int phase(int y){return Math.floorMod(422-y,120);}
 static final class Mark {long key=0xcbf29ce484222325L;long[] bits=new long[(120*90+63)/64];int ink=0;}
 static Mark countMark(Pixels raw){int[] l=disk(raw,0,69),r=disk(raw,330,399);if(l==null||r==null)return null;int cx=(l[0]+l[1]+r[0]+r[1])/4;Mark m=new Mark();for(int y=Math.max(0,r[2]-4);y<=Math.min(89,r[3]+3);y++)for(int x=Math.max(140,cx-48);x<=Math.min(259,cx+48);x++){int p=raw.rgb(x,y);boolean v=(p>>16&255)>=248&&(p>>8&255)>=240&&(p&255)>=220;if(v){int at=y*120+x-140;m.bits[at/64]|=1L<<(at%64);m.ink++;}m.key=(m.key^(v?1:0))*0x100000001b3L;}return m.ink<4?null:m;}
 // The bottom solid block's HP indicators are visible in its center. Ice has a crack after hit one.
 static int material(Pixels f,int p){int metal=0,ice=0;int y=390-p;for(int j=14;j<=76;j+=5)for(int x=179;x<=221;x+=6){if(metal(f.rgb(x,y+j)))metal++;}for(int j=26;j<=65;j+=4)for(int x:new int[]{162,166,234,238}){int c=f.rgb(x,y+j);if((c>>16&255)>145&&(c>>8&255)>165&&(c&255)>190&&Math.abs((c>>16&255)-(c&255))<105)ice++;}return metal>=22?2:ice>=17?1:0;}
 static int hp(Pixels f,int p,int kind){int y=390-p;if(kind==2){int n=0;for(int x=179;x<=221;x++)for(int j=58;j<=72;j++){int c=f.rgb(x,y+j);if((c>>16&255)>222&&(c>>8&255)>208&&(c&255)>112&&(c&255)<205)n++;}return n>=20?3:n>=8?2:1;}if(kind==1){int best=0;for(int off=-8;off<=4;off++){int crack=0;for(int j=14;j<=74;j+=2){float x=j<41?193-(j-8)*9f/33:j<50?184+(j-41)*20f/9:204-(j-50)*11f/29;for(int d=-1;d<=1;d++){int c=f.rgb(Math.round(x)+d,y+j+off);if((c>>16&255)>205&&(c>>8&255)>196&&(c&255)>170){crack++;break;}}}best=Math.max(best,crack);}return best>=17?1:2;}return 1;}
 public static Reading analyze(Pixels raw,int previous){
  Pixels f=align(raw);if(f==null||!game(f))return waitFor("CHECK CAL / MENU");Mark mark=countMark(raw);if(mark==null)return waitFor("HUD WAIT");
  List<Stripe> hits=scan(f,LEFT);hits.addAll(scan(f,RIGHT));
  int best=-1,weight=0;
  for(int p=0;p<120;p++){int w=0;for(Stripe s:hits)if(circular(p,phase(s.y))<=3)w+=s.score;if(w>weight){best=p;weight=w;}}
  // No detected stripe is NOT a valid blank if a weaker branch-shaped pattern is present.
  if(best<0){for(int y=304;y<=427;y++)if(score(f,LEFT,y)>=2||score(f,RIGHT,y)>=2)return waitFor("BRANCH UNCLEAR");best=0;}
  else {for(Stripe s:hits)if(circular(best,phase(s.y))>5&&s.score>=5)return waitFor("FRAME UNCLEAR");}
  if(best>=116)best-=120;
  // Upper and lower slots overlap when the animation has moved by almost a whole block.
  if(best>47)return waitFor("TREE MOVING");
  int bottomY=422-best,nextY=302-best,branch=0,next=0;
  for(Stripe s:hits){if(Math.abs(s.y-bottomY)<=6){if(branch!=0&&branch!=s.side)return waitFor("BOTH SIDES");branch=s.side;}else if(Math.abs(s.y-nextY)<=6){if(next!=0&&next!=s.side)return waitFor("NEXT UNCLEAR");next=s.side;}}
  // Search the actual lowest slot for weaker stripes before treating it as empty.
  if(branch==0){for(int y=bottomY-6;y<=bottomY+6;y++)if(score(f,LEFT,y)>=2||score(f,RIGHT,y)>=2)return waitFor("BRANCH UNCLEAR");}
  int side=branch!=0?-branch:next!=0?next:previous==LEFT?LEFT:RIGHT;int kind=material(f,best),hp=hp(f,best,kind);
  if(weight==0){ // With no branch stripes, infer reinforced block condition over the settled lower-slot range.
   for(int q=0;q<=16;q++){int k=material(f,q);if(k!=0){int h=hp(f,q,k);if(kind==0||h>hp){kind=k;hp=h;}}}
  }
  return new Reading(side,branch,best,kind,hp,mark.key,branch==LEFT?"BR L -> R":branch==RIGHT?"BR R -> L":"EMPTY",mark.bits,mark.ink);
 }
 public static int decide(Pixels f,int previous){return analyze(f,previous).side;}
}
