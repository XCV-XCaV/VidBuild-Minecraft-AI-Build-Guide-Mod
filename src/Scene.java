package vidbuild;

import java.util.*;
import java.util.stream.IntStream;

/** Pinhole camera registration against already mapped blocks.
 * A pose is scored by how uniform the image colour is inside each rendered
 * (material, face) region, so lighting and shaders do not need fixed thresholds.
 * Local axes: +x right, +y up, +z from the front of the build to the back. */
final class Scene {
    static final int W=426,H=240;
    /** Extra sky and vegetation cues for eye-level views. Overhead views score better without them. */
    record Pose(double x,double y,double z,double yaw,double pitch,double f){
        /** Returns u, v and depth. Depth at or below zero is behind the camera. */
        double[] project(double px,double py,double pz){
            double dx=px-x,dy=py-y,dz=pz-z;
            double cy=Math.cos(yaw),sy=Math.sin(yaw),cp=Math.cos(pitch),sp=Math.sin(pitch);
            double right=dx*cy-dz*sy,ahead=dx*sy+dz*cy;
            double depth=ahead*cp-dy*sp,up=ahead*sp+dy*cp;
            return new double[]{W/2.+f*right/depth,H/2.-f*up/depth,depth};
        }
        double[] ray(double u,double v){
            double r=(u-W/2.)/f,up=(H/2.-v)/f;
            double cy=Math.cos(yaw),sy=Math.sin(yaw),cp=Math.cos(pitch),sp=Math.sin(pitch);
            double ahead=cp+up*sp,dy=up*cp-sp;
            return new double[]{r*cy+ahead*sy,dy,-r*sy+ahead*cy};
        }
        Pose with(int axis,double d){
            return switch(axis){
                case 0->new Pose(x+d,y,z,yaw,pitch,f);case 1->new Pose(x,y+d,z,yaw,pitch,f);
                case 2->new Pose(x,y,z+d,yaw,pitch,f);case 3->new Pose(x,y,z,yaw+d,pitch,f);
                case 4->new Pose(x,y,z,yaw,pitch+d,f);default->new Pose(x,y,z,yaw,pitch,f*(1+d));
            };
        }
    }
    /** Dense grid of known blocks. Zero is air. Ground fills everything below y=0. */
    static final class World {
        static final int PAD=6,NY=26;
        final int nx,nz;
        final byte[] cell;
        World(int width,int depth){nx=width+2*PAD;nz=depth+2*PAD;cell=new byte[nx*nz*NY];}
        World copy(){var w=new World(nx-2*PAD,nz-2*PAD);System.arraycopy(cell,0,w.cell,0,cell.length);return w;}
        int index(int x,int y,int z){
            x+=PAD;y+=1;z+=PAD;
            return x<0||y<0||z<0||x>=nx||y>=NY||z>=nz?-1:(y*nz+z)*nx+x;
        }
        int get(int x,int y,int z){int i=index(x,y,z);return i<0?0:cell[i];}
        void set(int x,int y,int z,int id){int i=index(x,y,z);if(i>=0)cell[i]=(byte)id;}
        /** Region code of the first surface on a ray. 1 is ground, 0 is background,
         * otherwise material*8+face. The hit cell is written to out when supplied. */
        int cast(double ox,double oy,double oz,double[] d,int[] out){
            double t0=0,t1=1e9;
            double[] o={ox+PAD,oy+1,oz+PAD};int[] n={nx,NY,nz};
            int entry=-1;
            for(int a=0;a<3;a++){
                if(Math.abs(d[a])<1e-9){if(o[a]<0||o[a]>=n[a])t1=-1;continue;}
                double p=(0-o[a])/d[a],q=(n[a]-o[a])/d[a];
                if(p>q){double s=p;p=q;q=s;}
                if(p>t0){t0=p;entry=a;}
                t1=Math.min(t1,q);
            }
            double ground=d[1]<-1e-6?-oy/d[1]:1e9;
            if(t0<t1){
                int[] c=new int[3],step=new int[3];double[] next=new double[3],delta=new double[3];
                for(int a=0;a<3;a++){
                    double p=o[a]+d[a]*(t0+1e-7);
                    c[a]=Math.clamp((int)Math.floor(p),0,n[a]-1);
                    step[a]=d[a]>0?1:-1;delta[a]=Math.abs(d[a])<1e-9?1e9:Math.abs(1/d[a]);
                    next[a]=Math.abs(d[a])<1e-9?1e9:(c[a]+(d[a]>0?1:0)-o[a])/d[a];
                }
                int axis=entry<0?1:entry;double t=t0;
                while(true){
                    int id=cell[(c[1]*nz+c[2])*nx+c[0]];
                    if(id!=0){
                        if(out!=null){out[0]=c[0]-PAD;out[1]=c[1]-1;out[2]=c[2]-PAD;}
                        return id*8+axis*2+(step[axis]>0?0:1);
                    }
                    if(c[1]==0)return 1;
                    axis=next[0]<next[1]?(next[0]<next[2]?0:2):(next[1]<next[2]?1:2);
                    t=next[axis];c[axis]+=step[axis];next[axis]+=delta[axis];
                    if(c[axis]<0||c[axis]>=n[axis]||t>t1)break;
                }
            }
            return ground<400?1:0;
        }
    }
    /** Mean capped colour residual. Lower is better. */
    static double cost(World w,Pose p,byte[] rgb,int stride,double background){return cost(w,p,rgb,stride,background,false);}
    static double cost(World w,Pose p,byte[] rgb,int stride,double background,boolean cues){
        int cols=(W-stride/2)/stride+1,rows=(H-stride/2)/stride+1,n=0;
        int[] code=new int[cols*rows],at=new int[cols*rows];
        double[] sum=new double[4*1024];
        for(int v=stride/2;v<H;v+=stride)for(int u=stride/2;u<W;u+=stride){
            int c=w.cast(p.x,p.y,p.z,p.ray(u+.5,v+.5),null);
            int i=3*(v*W+u);code[n]=c;at[n++]=i;
            if(c!=0){sum[4*c]+=rgb[i]&255;sum[4*c+1]+=rgb[i+1]&255;sum[4*c+2]+=rgb[i+2]&255;sum[4*c+3]++;}
        }
        // Second mean excludes the builder and other outliers.
        double[] refined=new double[sum.length];
        for(int k=0;k<n;k++)if(code[k]!=0){
            int c=4*code[k],i=at[k];double e=0;
            for(int j=0;j<3;j++){double q=(rgb[i+j]&255)-sum[c+j]/sum[c+3];e+=q*q;}
            if(e<4800){for(int j=0;j<3;j++)refined[c+j]+=rgb[i+j]&255;refined[c+3]++;}
        }
        double total=0;int solid=0;
        for(int k=0;k<n;k++){
            int i=at[k];
            if(cues){
                // Vegetation belongs on the ground and beyond it. Open sky belongs above the horizon.
                int r=rgb[i]&255,g=rgb[i+1]&255,b=rgb[i+2]&255;
                boolean leaf=g>b*1.25&&g>r*1.02,sky=b>=g&&g>=r-4&&b>168||Math.min(r,Math.min(g,b))>214;
                if(code[k]==1&&!leaf)total+=1400;
                if(code[k]>=8&&(leaf||sky))total+=2600;
                if(code[k]==0){total+=leaf||sky?500:2400;continue;}
            }
            if(code[k]==0){total+=background;continue;}
            int c=4*code[k];double e=0;
            if(code[k]>=8)solid++;
            if(refined[c+3]<1){total+=4000;continue;}
            for(int j=0;j<3;j++){double q=(rgb[i+j]&255)-refined[c+j]/refined[c+3];e+=q*q;}
            total+=Math.min(e,4000);
        }
        return solid<n*.05?1e9:total/n;
    }
    static Pose refine(World w,Pose start,byte[] rgb,int stride,double background,double scale,boolean zoom){
        return descend(w,start,q->cost(w,q,rgb,stride,background),scale,zoom);
    }
    static Pose descend(World w,Pose start,java.util.function.ToDoubleFunction<Pose> score,double scale,boolean zoom){
        double[] step={.8*scale,.8*scale,.8*scale,.04*scale,.04*scale,.04*scale};
        Pose best=start;double val=score.applyAsDouble(best);
        for(int round=0;round<60;round++){
            boolean moved=false;
            for(int a=0;a<(zoom?6:5);a++)for(int s=-1;s<=1;s+=2){
                Pose q=best.with(a,s*step[a]);
                double c=score.applyAsDouble(q);
                if(c<val-1e-6){val=c;best=q;moved=true;}
            }
            // Coupled moves follow the usual pan/translate valleys.
            double r=Math.max(4,Math.hypot(best.x-w.nx/2.+World.PAD,best.z-w.nz/2.+World.PAD));
            for(int s=-1;s<=1;s+=2)for(int kind=0;kind<3;kind++){
                double a=s*step[3];Pose q=switch(kind){
                    case 0->best.with(0,-a*r*Math.cos(best.yaw)).with(2,a*r*Math.sin(best.yaw)).with(3,a);
                    case 1->best.with(1,a*r).with(4,a);
                    default->{double t=s*step[0];double[] d=best.ray(W/2.,H/2.);yield best.with(0,t*d[0]).with(1,t*d[1]).with(2,t*d[2]).with(5,zoom?-t/r:0);}
                };
                double c=score.applyAsDouble(q);
                if(c<val-1e-6){val=c;best=q;moved=true;}
            }
            if(!moved){for(int i=0;i<6;i++)step[i]*=.5;if(step[0]<.004)break;}
        }
        return best;
    }
    static byte[] blur(byte[] a){
        byte[] b=a.clone();
        for(int y=1;y<H-1;y++)for(int x=1;x<W-1;x++)for(int j=0;j<3;j++){
            int s=0;for(int v=-1;v<=1;v++)for(int u=-1;u<=1;u++)s+=a[3*((y+v)*W+x+u)+j]&255;
            b[3*(y*W+x)+j]=(byte)(s/9);
        }
        return b;
    }
    /** Follow camera motion using colours carried by known surfaces. New blocks, shadows and
     * the builder are outliers, and proposals never contribute to the camera estimate. */
    static Pose follow(World w,int width,int depth,Pose from,byte[] a,byte[] b,double scale){
        byte[] p=blur(a),q=blur(b);var pts=new ArrayList<double[]>();int[] cell=new int[3];
        for(int v=3;v<H-3;v+=3)for(int u=3;u<W-3;u+=3){
            double[] d=from.ray(u+.5,v+.5);int hit=w.cast(from.x,from.y,from.z,d,cell);
            if(hit==0)continue;
            double t;
            if(hit==1)t=-from.y/d[1];
            else{t=-1e9;double[] o={from.x,from.y,from.z};for(int k=0;k<3;k++)if(Math.abs(d[k])>1e-9)t=Math.max(t,((d[k]>0?cell[k]:cell[k]+1)-o[k])/d[k]);}
            double x=from.x+t*d[0],y=from.y+t*d[1],z=from.z+t*d[2];
            if(x<-9||z<-9||x>width+9||z>depth+9)continue;
            int i=3*(v*W+u);
            pts.add(new double[]{x,y,z,p[i]&255,p[i+1]&255,p[i+2]&255});
        }
        if(pts.size()<150)return null;
        return descend(w,from,c->{
            double sum=0;
            for(double[] s:pts){
                double[] uv=c.project(s[0],s[1],s[2]);
                double x=uv[0]-.5,y=uv[1]-.5;
                if(uv[2]<.1||x<0||y<0||x>=W-1||y>=H-1){sum+=500;continue;}
                int i=(int)x,j=(int)y;double r=x-i,t=y-j,e=0;
                for(int k=0;k<3;k++){
                    int n=3*(j*W+i)+k;
                    double m=((q[n]&255)*(1-r)+(q[n+3]&255)*r)*(1-t)+((q[n+3*W]&255)*(1-r)+(q[n+3*W+3]&255)*r)*t-s[3+k];
                    e+=m*m;
                }
                sum+=Math.min(e,500);
            }
            return sum/pts.size();
        },scale,false);
    }    record Fit(Pose pose,double cost){}
    /** Multi-start search. Every start looks towards the known build. */
    static List<Fit> search(World w,int width,int depth,byte[] rgb,double background,double[] focal,int samples,long seed){
        int top=1;
        for(int y=0;y<World.NY-1;y++)for(int x=0;x<width;x++)for(int z=0;z<depth;z++)if(w.get(x,y,z)!=0)top=y+1;
        final int high=top;
        var starts=IntStream.range(0,samples).parallel().mapToObj(i->{
            var r=new SplittableRandom(seed*31+i);
            double tx=r.nextDouble(width),tz=r.nextDouble(depth),ty=r.nextDouble(high+1.);
            double yaw=r.nextDouble(-Math.PI,Math.PI),pitch=Math.toRadians(r.nextDouble(-12,80));
            double dist=5+35*r.nextDouble()*r.nextDouble(),f=focal[r.nextInt(focal.length)];
            var p=new Pose(tx-dist*Math.cos(pitch)*Math.sin(yaw),ty+dist*Math.sin(pitch),tz-dist*Math.cos(pitch)*Math.cos(yaw),yaw,pitch,f);
            if(p.y<.4||w.get((int)Math.floor(p.x),(int)Math.floor(p.y),(int)Math.floor(p.z))!=0)return null;
            return new Fit(p,cost(w,p,rgb,12,background));
        }).filter(Objects::nonNull).sorted(Comparator.comparingDouble(Fit::cost)).limit(48).toList();
        return starts.parallelStream().map(s->{
            Pose p=refine(w,s.pose,rgb,8,background,1,focal.length>1);
            return new Fit(p,cost(w,p,rgb,6,background));
        }).sorted(Comparator.comparingDouble(Fit::cost)).toList();
    }
}
