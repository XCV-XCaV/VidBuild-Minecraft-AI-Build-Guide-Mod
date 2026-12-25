package vidbuild;

import java.util.*;
import java.util.stream.*;

/** Adds blocks that explain a registered view better than the current world. */
final class Grow {
    static final int W=Scene.W,H=Scene.H;
    static final double CAP=4000;
    record Cell(int x,int y,int z){}
    record Hit(Cell cell,int tall,int id,double gain,double good,int pixels){}
    final Scene.World world;
    final Scene.Pose pose;
    final int width,depth;
    int[] code=new int[W*H];
    final double[][] rays=new double[W*H][];
    final double[] range=new double[W*H];
    final boolean[] local=new boolean[W*H];
    double[][] palette=new double[1024][];
    Grow(Scene.World w,Scene.Pose p,int width,int depth){world=w;pose=p;this.width=width;this.depth=depth;
        for(int i=0;i<W*H;i++){rays[i]=p.ray(i%W+.5,i/W+.5);local[i]=near(i);}
    }

    static byte[] median(List<byte[]> frames){
        int n=frames.size();byte[] out=new byte[W*H*3];
        IntStream.range(0,H).parallel().forEach(row->{
            int[] a=new int[n];
            for(int i=row*W*3;i<(row+1)*W*3;i++){
                for(int k=0;k<n;k++)a[k]=frames.get(k)[i]&255;
                Arrays.sort(a);out[i]=(byte)a[n/2];
            }
        });
        return out;
    }
    void render(byte[] rgb){
        IntStream.range(0,H).parallel().forEach(v->{
            double[] o={pose.x(),pose.y(),pose.z()};int[] cell=new int[3];
            for(int i=v*W;i<(v+1)*W;i++){
                double[] d=rays[i];int c=world.cast(o[0],o[1],o[2],d,cell);code[i]=c;double t=1e9;
                if(c==1)t=-o[1]/d[1];
                else if(c!=0){t=-1e9;for(int a=0;a<3;a++)if(Math.abs(d[a])>1e-9)t=Math.max(t,((d[a]>0?cell[a]:cell[a]+1)-o[a])/d[a]);}
                range[i]=t;
            }
        });
        double[][] fresh=new double[1024][];
        var groups=new HashMap<Integer,List<Integer>>();
        for(int i=0;i<W*H;i++)if(code[i]!=0){
            // Ground colour is local to the build. Distant scenery is not a useful reference.
            if(code[i]==1&&!local[i])continue;
            groups.computeIfAbsent(code[i],_->new ArrayList<>()).add(i);
        }
        for(var e:groups.entrySet()){
            var list=e.getValue();if(list.size()<20)continue;
            double[] m=new double[3];int[] a=new int[list.size()];
            for(int j=0;j<3;j++){
                for(int k=0;k<a.length;k++)a[k]=rgb[3*list.get(k)+j]&255;
                Arrays.sort(a);m[j]=a[a.length/2];
            }
            fresh[e.getKey()]=m;
        }
        Arrays.fill(counts,0);groups.forEach((k,v)->counts[k]=v.size());
        for(int i=0;i<1024;i++)if(fresh[i]!=null)palette[i]=fresh[i];
        illuminate();
    }
    boolean near(int i){
        double[] d=pose.ray(i%W+.5,i/W+.5);if(d[1]>-1e-6)return false;
        double t=-pose.y()/d[1],x=pose.x()+t*d[0],z=pose.z()+t*d[2];
        return x>-6&&z>-6&&x<width+6&&z<depth+6;
    }
    /** Top faces look along +y from below in ray terms, so their face code is 3. */
    static final int TOP=3;
    double[][] shades=new double[1024][];
    double[] shade(int id,int face){return shades[id*8+face];}
    /** Light scales every material alike on one face direction. Transfer it from the material
     * whose side and top are both visible rather than letting an unseen side match any colour. */
    void illuminate(){
        double[][] next=palette.clone();
        for(int face=0;face<6;face++){
            double[] ratio=null;int best=0;
            for(int id=1;id<128;id++){
                double[] a=palette[id*8+face],b=palette[id*8+TOP];
                if(a!=null&&b!=null&&counts[id*8+face]>best){best=counts[id*8+face];ratio=new double[]{a[0]/Math.max(8,b[0]),a[1]/Math.max(8,b[1]),a[2]/Math.max(8,b[2])};}
            }
            if(ratio==null)continue;
            for(int id=1;id<128;id++){
                double[] b=palette[id*8+TOP];
                if(b==null||counts[id*8+face]>=60)continue;
                next[id*8+face]=new double[]{Math.min(255,b[0]*ratio[0]),Math.min(255,b[1]*ratio[1]),Math.min(255,b[2]*ratio[2])};
            }
        }
        shades=next;
    }
    final int[] counts=new int[1024];
    static double diff(byte[] rgb,int pixel,double[] m){
        double e=0;for(int j=0;j<3;j++){double q=(rgb[3*pixel+j]&255)-m[j];e+=q*q;}
        return Math.min(e,CAP);
    }
    /** Colour cost improvement if a cell were filled with a known material. */
    Hit test(Cell c,int tall,int id,byte[] rgb){
        double u0=1e9,v0=1e9,u1=-1e9,v1=-1e9;
        for(int k=0;k<8;k++){
            double[] p=pose.project(c.x+(k&1),c.y+(k>>1&1)*tall,c.z+(k>>2));
            if(p[2]<.2)return null;
            u0=Math.min(u0,p[0]);u1=Math.max(u1,p[0]);v0=Math.min(v0,p[1]);v1=Math.max(v1,p[1]);
        }
        if(u0<0||v0<0||u1>=W||v1>=H)return null;
        var pix=new ArrayList<int[]>();double[][] sum=new double[6][4];
        double[] o={pose.x(),pose.y(),pose.z()},lo={c.x,c.y,c.z},hi={c.x+1,c.y+tall,c.z+1};
        
        for(int v=(int)v0;v<=v1;v++)for(int u=(int)u0;u<=u1;u++){
            double[] d=rays[v*W+u];
            double t0=-1e9,t1=1e9;int face=-1;
            for(int a=0;a<3;a++){
                if(Math.abs(d[a])<1e-9){if(o[a]<lo[a]||o[a]>hi[a])t1=-1e9;continue;}
                double p=(lo[a]-o[a])/d[a],q=(hi[a]-o[a])/d[a];
                if(p>q){double s=p;p=q;q=s;}
                if(p>t0){t0=p;face=a*2+(d[a]>0?0:1);}
                t1=Math.min(t1,q);
            }
            if(t0>=t1||t0<=0)continue;
            // Ground is not an occluder. A cell resting on it may touch the same depth.
            if(code[v*W+u]>=8&&range[v*W+u]<t0+1e-6)continue;
            int i=v*W+u;pix.add(new int[]{i,face});
            for(int j=0;j<3;j++)sum[face][j]+=rgb[3*i+j]&255;
            sum[face][3]++;
        }
        if(pix.size()<14)return null;
        double gain=0;int good=0,known=0;
        double[][] ref=new double[6][];double[] extra=new double[6];
        for(int f=0;f<6;f++)if(sum[f][3]>0){
            ref[f]=shade(id,f);
            if(ref[f]!=null)known+=(int)sum[f][3];
            else{ref[f]=new double[]{sum[f][0]/sum[f][3],sum[f][1]/sum[f][3],sum[f][2]/sum[f][3]};extra[f]=500;}
        }
        if(known<8)return null;
        for(int[] p:pix){
            int now=code[p[0]];
            double before=now==0||palette[now]==null?1800:diff(rgb,p[0],palette[now]);
            double after=diff(rgb,p[0],ref[p[1]])+extra[p[1]];
            gain+=before-after;
            if(after<1700&&before-after>-250)good++;
        }
        return new Hit(c,tall,id,gain,good/(double)pix.size(),pix.size());
    }
    boolean solid(int x,int y,int z){return y<-1||world.get(x,y,z)!=0;}
    static final double LOOSE=12;
    /** Settled stacks and their last colour cost, shared between windows. */
    Map<Stack,Double> settled=new HashMap<>();
    static final double PRICE=9000,GOOD=.68;
    /** Stacks compete for the same pixels. Each accepted stack is rendered before the next round,
     * so an explanation at the wrong depth cannot reuse pixels already explained nearer the truth. */
    List<Hit> expand(byte[] rgb,int[] materials,int top){
        var added=new ArrayList<Hit>();
        var cache=new java.util.concurrent.ConcurrentHashMap<Cell,Optional<Hit>>();
        for(int pass=0;pass<160;pass++){
            render(rgb);
            // Reference colours settle as surfaces are added, so refresh every score periodically.
            if(pass%10==0)cache.clear();
            var bases=new ArrayList<Cell>();
            for(int z=-3;z<depth+3;z++)for(int x=-3;x<width+3;x++)for(int y=0;y<top;y++)
                if(world.get(x,y,z)==0&&(rests(world,x,y,z)||y>0&&beside(world,x,y,z,0)))bases.add(new Cell(x,y,z));
            var hits=bases.parallelStream().map(c->cache.computeIfAbsent(c,_->Optional.ofNullable(stack(c,materials,rgb,top))).orElse(null))
                .filter(Objects::nonNull).sorted(Comparator.comparingDouble((Hit h)->-h.gain)).toList();
            if(hits.isEmpty()){if(cache.isEmpty()||pass%10==0)break;cache.clear();continue;}
            int taken=0;
            for(var h:hits){
                if(h.gain<hits.getFirst().gain*.8||taken==4)break;
                for(int k=0;k<h.tall;k++){world.set(h.cell.x,h.cell.y+k,h.cell.z,h.id);added.add(new Hit(new Cell(h.cell.x,h.cell.y+k,h.cell.z),1,h.id,h.gain,h.good,h.pixels));}
                double[] box=bounds(h.cell,h.tall);
                cache.keySet().removeIf(c->{double[] q=bounds(c,top-c.y);return q[0]<=box[2]&&q[2]>=box[0]&&q[1]<=box[3]&&q[3]>=box[1];});
                taken++;
            }
        }
        return added;
    }
    record Stack(int x,int y,int z,int tall,int id){}
    /** Rendered colour cost of a world inside a pixel box, with fixed reference colours. */
    double energy(Scene.World w,byte[] rgb,double[] box){
        int u0=Math.max(0,(int)box[0]-1),v0=Math.max(0,(int)box[1]-1),u1=Math.min(W-1,(int)box[2]+1),v1=Math.min(H-1,(int)box[3]+1);
        double sum=0;
        for(int v=v0;v<=v1;v++)for(int u=u0;u<=u1;u++){
            int i=v*W+u,c=w.cast(pose.x(),pose.y(),pose.z(),rays[i],null);
            double[] m=c<8?palette[c]:shades[c];
            sum+=c==0?1800:m==null?2200:diff(rgb,i,m);
        }
        return sum;
    }
    static void paint(Scene.World w,Stack s,boolean on){for(int k=0;k<s.tall;k++)w.set(s.x,s.y+k,s.z,on?s.id:0);}
    double prior(Scene.World w,Stack s){
        double p=0;for(int k=0;k<s.tall;k++)p+=PRICE*support(w,s.x,s.y+k,s.z,s.id);return p;
    }
    /** Correct depth mistakes left by greedy growth. Compares whole rendered explanations. */
    int polish(byte[] rgb,Scene.World anchor,int[] materials,int top){
        int total=0;
        for(int round=0;round<6;round++){
            render(rgb);
            var stacks=new ArrayList<Stack>();
            for(int z=-3;z<depth+3;z++)for(int x=-3;x<width+3;x++)for(int y=0;y<top;y++){
                int id=world.get(x,y,z);if(id==0||anchor.get(x,y,z)!=0)continue;
                int n=1;while(y+n<top&&world.get(x,y+n,z)==id&&anchor.get(x,y+n,z)==0)n++;
                stacks.add(new Stack(x,y,z,n,id));y+=n-1;
            }
            int changed=0;
            for(var s:stacks){
                boolean intact=true;for(int k=0;k<s.tall;k++)intact&=world.get(s.x,s.y+k,s.z)==s.id;
                if(!intact)continue;
                double[] own=bounds(new Cell(s.x,s.y,s.z),s.tall);
                double level=energy(world,rgb,own)/Math.max(1,(own[2]-own[0])*(own[3]-own[1]));
                Double was=settled.get(s);
                if(was!=null&&level<was*1.12+25)continue;
                var moves=new ArrayList<Stack>();moves.add(null);
                for(int tall=Math.max(1,s.tall-2);tall<=Math.min(top-s.y,s.tall+2);tall++)
                    for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                        if(dx!=0&&dz!=0||dx==0&&dz==0&&tall==s.tall)continue;
                        boolean ok=s.y==0||solid(s.x+dx,s.y-1,s.z+dz);
                        if(dx!=0||dz!=0)for(int k=0;k<tall;k++)ok&=world.get(s.x+dx,s.y+k,s.z+dz)==0;
                        else for(int k=s.tall;k<tall;k++)ok&=world.get(s.x,s.y+k,s.z)==0;
                        if(ok)moves.add(new Stack(s.x+dx,s.y,s.z+dz,tall,s.id));
                    }
                var best=moves.parallelStream().map(m->{
                    double[] a=bounds(new Cell(s.x,s.y,s.z),s.tall),b=m==null?a:bounds(new Cell(m.x,m.y,m.z),m.tall);
                    double[] box={Math.min(a[0],b[0]),Math.min(a[1],b[1]),Math.max(a[2],b[2]),Math.max(a[3],b[3])};
                    var w=world.copy();double before=energy(w,rgb,box)+prior(w,s);
                    paint(w,s,false);double after=0;
                    if(m!=null){paint(w,m,true);after=prior(w,m);}
                    return Map.entry(energy(w,rgb,box)+after-before,Optional.ofNullable(m));
                }).min(Comparator.comparingDouble(Map.Entry::getKey)).orElseThrow();
                if(best.getKey()>=-4000)settled.put(s,level);else{
                    paint(world,s,false);best.getValue().ifPresent(m->paint(world,m,true));changed++;
                }
            }
            changed+=shiftRuns(rgb,anchor,top);
            total+=changed;
            // Repaired depth can expose evidence for cells rejected earlier.
            int more=expand(rgb,materials,top).size();
            if(changed+more==0)break;
        }
        return total;
    }    /** Neighbouring stacks hide each other, so a wall at the wrong depth must move as one run. */
    int shiftRuns(byte[] rgb,Scene.World anchor,int top){
        int changed=0;
        for(int axis=0;axis<2;axis++){
            var seen=new HashSet<Cell>();
            for(int z=-3;z<depth+3;z++)for(int x=-3;x<width+3;x++){
                var run=new ArrayList<Stack>();int u=x,v=z;
                while(u<width+3&&v<depth+3&&seen.add(new Cell(u,0,v))){
                    int id=anchor.get(u,0,v)!=0?0:world.get(u,0,v),n=0;
                    while(id!=0&&n<top&&world.get(u,n,v)==id)n++;
                    if(id==0||!run.isEmpty()&&id!=run.getFirst().id)break;
                    run.add(new Stack(u,0,v,n,id));if(axis==0)u++;else v++;
                }
                if(run.size()<2)continue;
                var options=new ArrayList<int[]>();
                for(int by=-3;by<=3;by++)for(int grow=-1;grow<=2;grow++)if(by!=0)options.add(new int[]{by,grow});
                record Shift(double gain,List<Stack> to){}
                final int ax=axis;
                var best=options.parallelStream().map(o->{
                    var to=new ArrayList<Stack>();var w=world.copy();double[] box={1e9,1e9,-1e9,-1e9};
                    for(var s:run){
                        int nx=s.x+(ax==1?o[0]:0),nz=s.z+(ax==0?o[0]:0),tall=Math.clamp(s.tall+o[1],1,top);
                        for(int k=0;k<tall;k++)if(world.get(nx,k,nz)!=0)return new Shift(0,null);
                        var m=new Stack(nx,0,nz,tall,s.id);to.add(m);
                        for(var q:List.of(s,m)){double[] b=bounds(new Cell(q.x,q.y,q.z),q.tall);box[0]=Math.min(box[0],b[0]);box[1]=Math.min(box[1],b[1]);box[2]=Math.max(box[2],b[2]);box[3]=Math.max(box[3],b[3]);}
                    }
                    double before=energy(w,rgb,box);for(var s:run)before+=prior(w,s);
                    for(var s:run)paint(w,s,false);for(var m:to)paint(w,m,true);
                    double after=energy(w,rgb,box);for(var m:to)after+=prior(w,m);
                    return new Shift(after-before,to);
                }).min(Comparator.comparingDouble(Shift::gain)).orElseThrow();
                if(best.gain<-4000){for(var s:run)paint(world,s,false);for(var m:best.to)paint(world,m,true);changed++;}
            }
        }
        return changed;
    }    record Proof(double margin,int pixels){}
    /** How much worse the image is explained without one cell, per visible pixel. */
    Proof proof(byte[] rgb,Cell c){
        double[] box=bounds(c,1);var w=world.copy();
        int seen=0;int[] at=new int[3];
        for(int v=Math.max(0,(int)box[1]);v<=Math.min(H-1,box[3]);v++)for(int u=Math.max(0,(int)box[0]);u<=Math.min(W-1,box[2]);u++)
            if(w.cast(pose.x(),pose.y(),pose.z(),rays[v*W+u],at)>=8&&at[0]==c.x&&at[1]==c.y&&at[2]==c.z)seen++;
        double before=energy(w,rgb,box);w.set(c.x,c.y,c.z,0);
        return new Proof(seen==0?0:(energy(w,rgb,box)-before)/seen,seen);
    }    double[] bounds(Cell c,int tall){
        double[] r={1e9,1e9,-1e9,-1e9};
        for(int k=0;k<8;k++){
            double[] p=pose.project(c.x+(k&1),c.y+(k>>1&1)*tall,c.z+(k>>2));
            if(p[2]<.2)return new double[]{-1e9,-1e9,1e9,1e9};
            r[0]=Math.min(r[0],p[0]);r[1]=Math.min(r[1],p[1]);r[2]=Math.max(r[2],p[0]);r[3]=Math.max(r[3],p[1]);
        }
        return r;
    }
    static boolean rests(Scene.World w,int x,int y,int z){return y==0||w.get(x,y-1,z)!=0;}
    static boolean beside(Scene.World w,int x,int y,int z,int id){
        int[] n={w.get(x-1,y,z),w.get(x+1,y,z),w.get(x,y,z-1),w.get(x,y,z+1)};
        for(int k:n)if(id==0?k!=0:k==id)return true;
        return false;
    }
    /** General building prior. Blocks usually continue the same material upward, or a level deck sideways. */
    static double support(Scene.World w,int x,int y,int z,int id){
        return w.get(x,y-1,z)==id?1:y>0&&beside(w,x,y,z,id)?3:LOOSE;
    }
    Hit stack(Cell c,int[] materials,byte[] rgb,int top){
        Hit best=null;double value=0;
        boolean rests=rests(world,c.x,c.y,c.z);
        for(int id:materials)for(int tall=1;tall<=(rests?top-c.y:1)&&world.get(c.x,c.y+tall-1,c.z)==0;tall++){
            Hit h=test(c,tall,id,rgb);
            if(h==null||h.good<GOOD||h.gain<h.pixels*180)continue;
            double v=(h.gain-PRICE*tall)*(world.get(c.x,c.y-1,c.z)==id?1.6:1);
            if(!rests)v=h.gain-PRICE*support(world,c.x,c.y,c.z,id);
            if(v>value){value=v;best=new Hit(c,tall,id,v,h.good,h.pixels);}
        }
        return best;
    }
}