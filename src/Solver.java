package vidbuild;

import java.util.*;

/** Reconstructs one continuous shot in world space. The camera is registered from known
 * blocks, followed photometrically, and every one-second window is explained by a voxel
 * world that stays correctable until the shot ends. */
final class Solver {
    static final int SPAN=10;
    /** A rival camera must explain the frame at least this much worse. */
    static final double DISTINCT=1.10;
    static final double MARGIN=300;
    static final int PIXELS=8;
    /** Minecraft's default vertical field of view is 70 degrees. */
    static final double FOCAL=Scene.H/2./Math.tan(Math.toRadians(35));

    record Registration(Scene.Pose pose,double cost,double ratio){
        boolean distinct(){return pose!=null&&ratio>=DISTINCT;}
        /** The same place within normal camera travel, using the limits that define a rival camera. */
        boolean near(Registration o){
            return pose!=null&&o.pose!=null&&Math.hypot(Math.hypot(pose.x()-o.pose.x(),pose.z()-o.pose.z()),pose.y()-o.pose.y())<=3
                &&Math.abs(Math.IEEEremainder(pose.yaw()-o.pose.yaw(),2*Math.PI))<=.35;
        }
    }
    record Change(Grow.Cell cell,int id,boolean placed,int frame,int early,double margin,int pixels,int windows,boolean watched,int u,int v){}
    record Result(List<Change> changes,List<Change> uncertain,Scene.World world,List<Scene.Pose> poses){}

    static Registration register(Scene.World known,int width,int depth,byte[] image){
        var fits=Scene.search(known,width,depth,image,2200,new double[]{FOCAL},16000,7);
        if(fits.isEmpty())return new Registration(null,1e9,0);
        var best=fits.getFirst();var p=best.pose();
        double rival=fits.stream().filter(q->{
            var o=q.pose();double turn=Math.abs(Math.IEEEremainder(o.yaw()-p.yaw(),2*Math.PI));
            return Math.hypot(Math.hypot(o.x()-p.x(),o.z()-p.z()),o.y()-p.y())>3||turn>.35;
        }).mapToDouble(Scene.Fit::cost).findFirst().orElse(best.cost()*2);
        return new Registration(Scene.refine(known,p,image,2,2200,.2,false),best.cost(),rival/best.cost());
    }

    static Result solve(List<byte[]> frames,int[] numbers,Scene.World known,int[] materials,Scene.Pose start,int width,int depth){
        Scene.World world=known.copy(),prior=known;
        var states=new ArrayList<Scene.World>();var poses=new ArrayList<Scene.Pose>();var images=new ArrayList<byte[]>();
        var settled=new HashMap<Grow.Stack,Double>();
        var pose=start;byte[] old=null;
        int height=0;
        for(int y=0;y<Scene.World.NY-1;y++)for(int z=0;z<depth;z++)for(int x=0;x<width;x++)if(known.get(x,y,z)!=0)height=y+1;
        for(int i=0;i+SPAN<=frames.size();i+=SPAN){
            var img=Grow.median(frames.subList(i,i+SPAN));
            if(old!=null){
                // Proposals that appeared in only one window must not steer the camera.
                var stable=world.copy();
                for(int k=0;k<stable.cell.length;k++)if(prior.cell[k]!=stable.cell[k])stable.cell[k]=known.cell[k];
                var next=Scene.follow(stable,width,depth,pose,old,img,.1);
                if(next==null)break;
                pose=next;
            }
            old=img;prior=world.copy();
            int top=Math.min(Scene.World.NY-2,height+5);
            var g=new Grow(world,pose,width,depth);
            if(i/SPAN%3==2)settled.clear();
            g.settled=settled;
            g.expand(img,materials,top);g.polish(img,known,materials,top);
            states.add(world.copy());poses.add(pose);images.add(img);
        }
        return summarize(states,poses,images,frames,numbers,known,width,depth);
    }

    private static Result summarize(List<Scene.World> states,List<Scene.Pose> poses,List<byte[]> images,List<byte[]> frames,int[] numbers,Scene.World known,int width,int depth){
        var changes=new ArrayList<Change>();var weak=new ArrayList<Change>();
        int n=states.size();
        if(n==0)return new Result(changes,weak,known,poses);
        var result=known.copy();
        var views=new Grow[n];
        for(int i=0;i<n;i++){views[i]=new Grow(states.get(i).copy(),poses.get(i),width,depth);views[i].render(images.get(i));}
        for(int k=0;k<known.cell.length;k++){
            if(known.cell[k]!=0)continue;
            int x=k%known.nx-Scene.World.PAD,z=k/known.nx%known.nz-Scene.World.PAD,y=k/known.nx/known.nz-1;
            var cell=new Grow.Cell(x,y,z);
            // Split the window sequence into runs that agree on one material.
            for(int i=0;i<n;){
                int id=states.get(i).cell[k];
                if(id==0){i++;continue;}
                int j=i;while(j+1<n&&states.get(j+1).cell[k]==id)j++;
                boolean last=j==n-1;int length=j-i+1;
                Grow.Proof best=new Grow.Proof(0,0);int at=i;
                for(int w=i;w<=j;w++){
                    var proof=views[w].proof(images.get(w),cell);
                    if(proof.pixels()>=PIXELS&&proof.margin()>best.margin()){best=proof;at=w;}
                }
                double[] uv=poses.get(at).project(x+.5,y+.5,z+.5);
                // One window alone cannot be told apart from the builder standing still.
                boolean strong=best.margin()>=MARGIN&&length>=2;
                int first=onset(views[i],frames,cell,i);
                var place=new Change(cell,id,true,numbers[first],numbers[Math.max(0,i*SPAN-SPAN)],best.margin(),best.pixels(),length,i>0,(int)uv[0],(int)uv[1]);
                if(last){
                    if(strong){changes.add(place);result.cell[k]=(byte)id;}else weak.add(place);
                }else if(strong&&length>=3&&n-1-j>=2){
                    // A long supported run followed by lasting absence is a removal, not a correction.
                    changes.add(place);
                    changes.add(new Change(cell,id,false,numbers[(j+1)*SPAN],numbers[j*SPAN],best.margin(),best.pixels(),n-1-j,true,(int)uv[0],(int)uv[1]));
                }
                i=j+1;
            }
        }
        return new Result(changes,weak,result,poses);
    }
    /** Compression noise and window timing can tip a weak decision. Solve the shot with three
     * staggered window grids and keep what at least two agree on. The rest is uncertain. */
    static Result agree(List<byte[]> frames,int[] numbers,Scene.World known,int[] materials,Scene.Pose start,int width,int depth){
        int[] offsets={0,3,6};
        var runs=Arrays.stream(offsets).parallel().mapToObj(o->solve(frames.subList(o,frames.size()),Arrays.copyOfRange(numbers,o,numbers.length),known,materials,start,width,depth)).toList();
        record Key(Grow.Cell cell,int id,boolean placed){}
        var votes=new LinkedHashMap<Key,List<Change>>();
        for(var r:runs){
            var own=new LinkedHashMap<Key,Change>();
            for(var c:r.changes())own.putIfAbsent(new Key(c.cell(),c.id(),c.placed()),c);
            own.forEach((k,c)->votes.computeIfAbsent(k,_->new ArrayList<>()).add(c));
        }
        var world=known.copy();var kept=new ArrayList<Change>();var weak=new LinkedHashMap<Grow.Cell,Change>();
        votes.forEach((k,list)->{
            // A placement that was later undone needs every solution to see both changes.
            int all=offsets.length;
            boolean gone=votes.getOrDefault(new Key(k.cell,k.id,false),List.of()).size()==all&&votes.getOrDefault(new Key(k.cell,k.id,true),List.of()).size()==all;
            var c=list.stream().sorted(Comparator.comparingInt(Change::frame)).toList().get(list.size()/2);
            if(!k.placed){if(gone)kept.add(c);return;}
            long live=runs.stream().filter(r->r.world().get(k.cell.x(),k.cell.y(),k.cell.z())==k.id).count();
            if(gone)kept.add(c);
            else if(live>=2){kept.add(c);world.set(k.cell.x(),k.cell.y(),k.cell.z(),k.id);}
            else if(live==1)weak.putIfAbsent(k.cell,c);
        });
        // A block that does not continue its own material up from the foundation is an unusual claim.
        // It needs all three solutions. Work upward so an unsupported base also releases its stack.
        for(int y=0;y<Scene.World.NY-1;y++)for(int z=-Scene.World.PAD;z<depth+Scene.World.PAD;z++)for(int x=-Scene.World.PAD;x<width+Scene.World.PAD;x++){
            int id=world.get(x,y,z);if(id==0||known.get(x,y,z)!=0||world.get(x,y-1,z)==id)continue;
            final int u=x,v=y,q=z;
            if(runs.stream().allMatch(r->r.world().get(u,v,q)==id))continue;
            var cell=new Grow.Cell(x,y,z);world.set(x,y,z,0);
            for(var i=kept.iterator();i.hasNext();){var c=i.next();if(c.cell().equals(cell)&&c.id()==id&&c.placed()){i.remove();weak.putIfAbsent(cell,c);break;}}
        }
        for(var r:runs)for(var c:r.uncertain())if(world.get(c.cell().x(),c.cell().y(),c.cell().z())==0)weak.putIfAbsent(c.cell(),c);
        kept.sort(Comparator.comparingInt(Change::frame).thenComparing(c->!c.placed()));
        return new Result(kept,new ArrayList<>(weak.values()),world,runs.getFirst().poses());
    }
    /** Blocks that a separate camera view also needs. After a cut the frame can contain furniture the
     * solver has no shapes for, so such views may support existing blocks but never add new ones. */
    static Set<Grow.Cell> confirm(List<byte[]> frames,Scene.World world,Scene.Pose pose,int width,int depth){
        var votes=new HashMap<Grow.Cell,Integer>();byte[] old=null;
        for(int i=0;i<3&&(i+1)*SPAN<=frames.size();i++){
            var img=Grow.median(frames.subList(i*SPAN,(i+1)*SPAN));
            if(old!=null){pose=Scene.follow(world,width,depth,pose,old,img,.1);if(pose==null)break;}
            old=img;
            var g=new Grow(world.copy(),pose,width,depth);g.render(img);
            for(int y=0;y<Scene.World.NY-1;y++)for(int z=-3;z<depth+3;z++)for(int x=-3;x<width+3;x++)if(world.get(x,y,z)!=0){
                var cell=new Grow.Cell(x,y,z);var p=g.proof(img,cell);
                if(p.pixels()>=PIXELS&&p.margin()>=MARGIN)votes.merge(cell,1,Integer::sum);
            }
        }
        votes.values().removeIf(v->v<2);
        return votes.keySet();
    }
    /** Earliest sampled frame near the first supporting window where the cell improves the image. */
    private static int onset(Grow view,List<byte[]> frames,Grow.Cell c,int window){
        int end=Math.min(frames.size()-1,window*SPAN+SPAN-1),begin=Math.max(0,window*SPAN-SPAN),first=end;
        double[] box=view.bounds(c,1);var without=view.world.copy();without.set(c.x(),c.y(),c.z(),0);
        for(int i=end;i>=begin;i--){
            byte[] img=frames.get(i);
            if(view.energy(view.world,img,box)<view.energy(without,img,box))first=i;
            else if(first-i>2)break;
        }
        return first;
    }
}
