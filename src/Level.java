package vidbuild;

import java.util.*;
import java.util.stream.*;

/** Finds level decks, such as an upper floor, in a shot whose camera is already registered.
 * A deck is one plane of a known material. Its height is chosen by comparing whole rendered
 * explanations, and each block needs its own visible top surface and lasting change. */
final class Level {
    static final int PIXELS=8,TAIL=3;
    static final double MATCH=.65,GAIN=.03,RIVAL=1.25;
    record Block(Grow.Cell cell,int id,int frame,int early,boolean watched,double share,int pixels,int u,int v){}
    record Deck(int y,int id,double before,double cost,double rival,List<Block> blocks,List<Block> weak,List<Scene.Pose> path,double[] colour,double[] below){}

    static double[] chroma(double[] c){double s=Math.max(30,c[0]+c[1]+c[2]);return new double[]{c[0]/s,c[1]/s,c[2]/s};}
    static double hue(double[] a,double[] b){double[] p=chroma(a),q=chroma(b);return Math.abs(p[0]-q[0])+Math.abs(p[1]-q[1])+Math.abs(p[2]-q[2]);}
    static double[] rgb(byte[] a,int i){return new double[]{a[3*i]&255,a[3*i+1]&255,a[3*i+2]&255};}
    static double[] median(List<double[]> l){
        double[] m=new double[3];for(int j=0;j<3;j++){final int k=j;m[j]=l.stream().mapToDouble(c->c[k]).sorted().skip(l.size()/2).findFirst().orElse(0);}return m;
    }
    /** Pixels whose first surface would be the top of each cell of a full deck at height y. */
    static Map<Grow.Cell,List<Integer>> tops(Scene.World known,Scene.Pose p,int width,int depth,int y){
        var w=known.copy();
        for(int z=0;z<depth;z++)for(int x=0;x<width;x++)if(w.get(x,y,z)==0)w.set(x,y,z,7);
        var out=new HashMap<Grow.Cell,List<Integer>>();int[] at=new int[3];
        for(int i=0;i<Scene.W*Scene.H;i++){
            int c=w.cast(p.x(),p.y(),p.z(),p.ray(i%Scene.W+.5,i/Scene.W+.5),at);
            if(c==7*8+Grow.TOP)out.computeIfAbsent(new Grow.Cell(at[0],at[1],at[2]),_->new ArrayList<>()).add(i);
        }
        return out;
    }
    static double share(byte[] img,List<Integer> pixels,double[] colour){
        int n=0;for(int i:pixels)if(Grow.diff(img,i,colour)<1700)n++;return n/(double)pixels.size();
    }
    /** As above, but a pixel must also look more like the deck than like the same material further down. */
    static double share(byte[] img,List<Integer> pixels,double[] colour,double[] below){
        int n=0;for(int i:pixels){double d=Grow.diff(img,i,colour);if(d<1700&&(below==null||d<Grow.diff(img,i,below)))n++;}return n/(double)pixels.size();
    }
    static Scene.Pose between(Scene.Pose a,Scene.Pose b,double t){
        return new Scene.Pose(a.x()+(b.x()-a.x())*t,a.y()+(b.y()-a.y())*t,a.z()+(b.z()-a.z())*t,a.yaw()+Math.IEEEremainder(b.yaw()-a.yaw(),2*Math.PI)*t,a.pitch()+(b.pitch()-a.pitch())*t,a.f());
    }
    static List<Deck> find(List<byte[]> frames,int[] numbers,Scene.World known,int[] materials,Scene.Pose start,int width,int depth){
        int total=frames.size(),n=total/Solver.SPAN;if(n<2)return List.of();
        // A short last window ends on the last frame, so work finished just before a cut still counts.
        int[] starts=new int[n+1],spans=new int[n+1];
        for(int k=0;k<n;k++){starts[k]=k*Solver.SPAN;spans[k]=Solver.SPAN;}
        starts[n]=total-TAIL;spans[n]=TAIL;n++;
        double[] mid=new double[n];for(int k=0;k<n;k++)mid[k]=starts[k]+(spans[k]-1)/2.;
        var poses=new ArrayList<Scene.Pose>();var images=new ArrayList<byte[]>();var pose=start;
        for(int k=0;k<n;k++){
            var img=Grow.median(frames.subList(starts[k],starts[k]+spans[k]));
            pose=k==0?Scene.refine(known,pose,img,2,2200,.1,false):Scene.follow(known,width,depth,pose,images.getLast(),img,.1);
            if(pose==null)return List.of();
            poses.add(pose);images.add(img);
        }
        // Reference colours come from surfaces that are already known. Hue survives a change of light.
        var first=new Grow(known.copy(),poses.getFirst(),width,depth);first.render(images.getFirst());
        int height=0;for(int y=0;y<Scene.World.NY-1;y++)for(int z=0;z<depth;z++)for(int x=0;x<width;x++)if(known.get(x,y,z)!=0)height=y;
        var end=poses.getLast();var last=images.getLast();
        double before=Scene.cost(known,end,last,2,2200);
        record Option(int y,int id,double cost,double[] colour,Set<Grow.Cell> cells,Map<Grow.Cell,List<Integer>> tops){}
        var options=new ArrayList<Option>();
        for(int id:materials){
            double[] ref=first.palette[id*8+Grow.TOP];if(ref==null)continue;
            for(int y=1;y<=height+1;y++){
                var tops=tops(known,end,width,depth,y);var like=new ArrayList<double[]>();
                for(var l:tops.values())for(int i:l){double[] c=rgb(last,i);if(hue(c,ref)<.12)like.add(c);}
                if(like.size()<200)continue;
                double[] colour=median(like);var cells=new HashSet<Grow.Cell>();
                tops.forEach((c,l)->{if(l.size()>=PIXELS&&share(last,l,colour)>=MATCH)cells.add(c);});
                attached(cells,known);if(cells.size()<6)continue;
                var w=known.copy();for(var c:cells)w.set(c.x(),c.y(),c.z(),id);
                options.add(new Option(y,id,Scene.cost(w,end,last,2,2200),colour,cells,tops));
            }
        }
        if(options.isEmpty())return List.of();
        options.sort(Comparator.comparingDouble(Option::cost));var best=options.getFirst();
        // How much more of the picture this height explains than the next best height does.
        double next=options.stream().skip(1).mapToDouble(o->before-o.cost).findFirst().orElse(0);
        double rival=next<=0?9:(before-best.cost)/next;
        if(Boolean.getBoolean("vidbuild.trace"))for(var o:options)System.out.printf("  deck y=%d id=%d cells=%d cost %.0f of %.0f%n",o.y,o.id,o.cells.size(),o.cost,before);
        if(best.cost>before*(1-GAIN)||rival<RIVAL)return List.of();
        // Follow each accepted block back through the shot.
        var present=new HashMap<Grow.Cell,boolean[]>();
        var path=new ArrayList<Scene.Pose>();
        double[] floor=first.palette[best.id*8+Grow.TOP],below=floor!=null&&Arrays.stream(new int[]{0,1,2}).mapToDouble(j->Math.pow(floor[j]-best.colour[j],2)).sum()<300?null:floor;
        for(int f=0;f<total;f++){
            int a=0;while(a<n-2&&f>mid[a+1])a++;double t=(f-mid[a])/(mid[a+1]-mid[a]);
            var q=between(poses.get(a),poses.get(a+1),Math.clamp(t,-.5,1.5));var img=frames.get(f);final int at=f;
            path.add(q);
            tops(known,q,width,depth,best.y).forEach((c,l)->{
                if(best.cells.contains(c)&&l.size()>=PIXELS)present.computeIfAbsent(c,_->new boolean[total])[at]=share(img,l,best.colour,below)>=MATCH;
            });
        }
        var sure=new ArrayList<Block>();var weak=new ArrayList<Block>();
        for(var c:best.cells){
            boolean[] on=present.getOrDefault(c,new boolean[total]);int begin=total,seen=0,score=0,top=0;
            // The latest change point that best separates absence from presence.
            for(int f=total-1;f>=0;f--){score+=on[f]?1:-2;if(score>top){top=score;begin=f;}}
            for(int f=begin;f<total;f++)if(on[f])seen++;
            var l=best.tops.get(c);double[] uv=end.project(c.x()+.5,c.y()+1,c.z()+.5);
            var b=new Block(c,best.id,numbers[Math.min(begin,total-1)],numbers[Math.max(0,begin-1)],begin>0,share(last,l,best.colour),l.size(),(int)uv[0],(int)uv[1]);
            (total-begin>=3&&seen>=3?sure:weak).add(b);
        }
        // Openings mostly hidden by something in front stay on the uncertain list.
        best.tops.forEach((c,l)->{
            if(best.cells.contains(c)||l.size()>=PIXELS&&share(last,l,best.colour)<.3)return;
            int beside=0;for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})if(best.cells.contains(new Grow.Cell(c.x()+d[0],c.y(),c.z()+d[1])))beside++;
            if(beside>=2){double[] uv=end.project(c.x()+.5,c.y()+1,c.z()+.5);weak.add(new Block(c,best.id,numbers[total-1],numbers[0],false,share(last,l,best.colour),l.size(),(int)uv[0],(int)uv[1]));}
        });
        // A block that looks present from the first frame, among neighbours that were watched arriving, was
        // probably lit floor showing through. Date it with its neighbours and keep the wide earliest frame.
        var when=sure.stream().filter(Block::watched).collect(Collectors.toMap(Block::cell,Block::frame));
        sure.replaceAll(b->{
            if(b.watched)return b;int around=0;var near=new ArrayList<Integer>();
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){var q=new Grow.Cell(b.cell.x()+dx,b.cell.y(),b.cell.z()+dz);if(q.equals(b.cell)||!best.cells.contains(q))continue;around++;if(when.containsKey(q))near.add(when.get(q));}
            if(near.size()<3||near.size()*2<=around)return b;Collections.sort(near);
            return new Block(b.cell,b.id,near.get(near.size()/2),numbers[0],false,b.share,b.pixels,b.u,b.v);
        });
        sure.sort(Comparator.comparingInt(Block::frame));
        return List.of(new Deck(best.y,best.id,before,best.cost,rival,sure,weak,path,best.colour,below));
    }
    /** A deck block must connect through the deck to something already known at its own level. */
    static void attached(Set<Grow.Cell> cells,Scene.World known){
        var ok=new HashSet<Grow.Cell>();var todo=new ArrayDeque<Grow.Cell>();
        for(var c:cells)if(Grow.beside(known,c.x(),c.y(),c.z(),0)||known.get(c.x(),c.y()-1,c.z())!=0){ok.add(c);todo.add(c);}
        while(!todo.isEmpty()){var c=todo.poll();for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){var q=new Grow.Cell(c.x()+d[0],c.y(),c.z()+d[1]);if(cells.contains(q)&&ok.add(q))todo.add(q);}}
        cells.retainAll(ok);
    }
}
