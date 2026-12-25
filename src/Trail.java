package vidbuild;

import java.util.*;
import static vidbuild.Tracker.*;

/** Projected sample path in the detector's camera. Keep coordinates instead of frame buffers.
 * Positive kinds index the segmentation mask. Negative kinds select a colour detector. */
record Trail(Site site,String block,String view,int start,int step,int[] points,
             int kind,double threshold,int radius,double[] colour,double[] below){
    static int pack(double u,double v){
        int x=round(u),y=round(v);
        return x<0||x>=W||y<0||y>=H?-1:y*W+x;
    }
    static Trail mask(Site s,String id,String view,List<Frame> seq,Probe p,int mask,int threshold,int r){
        int[] track=new int[seq.size()];
        for(int i=0;i<track.length;i++){int[] pt=p.at(i);track[i]=pack(pt[0],pt[1]);}
        return new Trail(s,id,view,seq.getFirst().n(),1,track,mask,threshold/100.,r,null,null);
    }
    static Trail upper(Site s,String id,String view,List<Frame> seq,Upper.Path2 path,int kind,double threshold,int r,int from,int to){
        int[] track=new int[to-from];
        for(int i=from;i<to;i++){var uv=path.at(i);track[i-from]=uv[2]<1?-1:pack(uv[0],uv[1]);}
        return new Trail(s,id,view,seq.get(from).n(),3,track,-1-kind,threshold,r,null,null);
    }
    static Trail deck(Site s,String id,List<Frame> clip,Level.Deck deck){
        int[] track=new int[clip.size()];
        for(int i=0;i<track.length;i++){
            var uv=deck.path().get(i).project(s.x()+.5,s.y()+1,s.z()+.5);
            track[i]=uv[2]<1?-1:pack(uv[0],uv[1]);
        }
        return new Trail(s,id,"deck",clip.getFirst().n(),3,track,0,.6,1,deck.colour(),deck.below());
    }
    static Trail wall(Site s,String id,List<Frame> clip,List<Scene.Pose> poses,Scene.Pose start,int material){
        int[] track=new int[clip.size()];
        for(int i=0;i<track.length;i++){
            double t=Math.clamp((i+.5)/Solver.SPAN-.5,0.,Math.max(0,poses.size()-1));
            int a=(int)t;
            var p=poses.isEmpty()?start:Level.between(poses.get(a),poses.get(Math.min(a+1,poses.size()-1)),t-a);
            var uv=p.project(s.x()+.5,s.y()+.5,s.z()+.5);
            track[i]=uv[2]<1?-1:pack(uv[0],uv[1]);
        }
        return new Trail(s,id,"voxel",clip.getFirst().n(),3,track,material==1?STONE:PLANK,.60,2,null,null);
    }
    int end(){return start+step*(points.length-1);}
    int at(double tick){
        double t=Math.clamp((tick-start)/step,0.,points.length-1.);
        int i=(int)t,a=points[i],b=points[Math.min(i+1,points.length-1)];
        if(a<0||b<0||a==b)return a;
        double f=t-i;
        return pack((a%W)*(1-f)+(b%W)*f,(a/W)*(1-f)+(b/W)*f);
    }
    int percent(byte[] rgb,int pixel){
        if(pixel<0)return -1;
        int x=pixel%W,y=pixel/W,r=radius;
        if(x<r||x>=W-r||y<r||y>=H-r)return -1;
        int good=0,horizontal=0,vertical=0;
        boolean grain=kind==-1-Upper.SUNLIT;
        for(int v=y-r;v<=y+r;v++)for(int u=x-r;u<=x+r;u++){
            int i=v*W+u,k=i*3;
            if(kind==0){
                double d=Grow.diff(rgb,i,colour);
                if(d<1700&&(below==null||d<Grow.diff(rgb,i,below)))good++;
            }else{
                int red=rgb[k]&255,green=rgb[k+1]&255,blue=rgb[k+2]&255;
                if(kind>0?(Tracker.kind(red,green,blue)&kind)!=0:Upper.matches(-kind-1,red,green,blue))good++;
                if(grain){
                    int value=red+green*2+blue;
                    if(u>x-r)horizontal+=Math.abs(value-luma(rgb,k-3));
                    if(v>y-r)vertical+=Math.abs(value-luma(rgb,k-W*3));
                }
            }
        }
        // Vertical timber grain has stronger gradients across the post than
        // along it, including when the floor behind it is the same colour.
        if(grain&&(horizontal<4*10*(2*r+1)*2*r||horizontal<1.35*vertical))return 0;
        return round(100.*good/((2*r+1)*(2*r+1)));
    }
    static int luma(byte[] rgb,int k){return (rgb[k]&255)+2*(rgb[k+1]&255)+(rgb[k+2]&255);}
}
