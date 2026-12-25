package vidbuild;
import java.util.*;
import java.util.stream.IntStream;
import static vidbuild.Tracker.*;
import static vidbuild.Finish.Room;

/** A second registration path for raised floors. Match the visible deck boundary,
 * the interior wood and the neighbouring entrance. Validate with later images.
 * No geometry is added to the reference map during the fit. */
final class Upper {
    static final int EDGE=0, BOARD=1, LIGHT=2, TRUNK=3, OAK=4;
    static final double F=Solver.FOCAL;
    record Sample(double x,double y,double z,int label){}
    record Match(Room room, Scene.Pose pose,double loss){}
    static final class Pixels {
        final float[][] map=new float[5][W*H];
        final byte[] rgb;
        int lamps;
        Pixels(byte[] image){
            rgb=image;
            for(int i=0;i<W*H;i++){
                int r=image[i*3]&255,g=image[i*3+1]&255,b=image[i*3+2]&255;
                boolean stone=r>105&&Math.abs(r-g)<29&&Math.abs(g-b)<36&&Math.abs(r-b)<51&&b<231;
                boolean warm=r-g>22&&g-b>26;
                boolean wood=warm&&r>117&&g>77&&b<148;
                boolean lamp=r>=252&&g>224&&b<210&&g-b>53;
                if(lamp)lamps++;
                map[EDGE][i]=stone?0:50;
                map[BOARD][i]=wood?0:50;
                map[LIGHT][i]=lamp?0:50;
                map[TRUNK][i]=warm&&r>65&&g<163&&b<113?0:50;
                map[OAK][i]=warm&&g>151&&b>65?0:50;
            }
            for(var field:map)distance(field);
        }
        static void distance(float[] field){
            for(int i=0;i<field.length;i++){
                if(i%W!=0)field[i]=Math.min(field[i],field[i-1]+1);
                if(i>=W)field[i]=Math.min(field[i],field[i-W]+1);
            }
            for(int i=field.length-1;i>=0;i--){
                if(i%W!=W-1)field[i]=Math.min(field[i],field[i+1]+1);
                if(i+W<field.length)field[i]=Math.min(field[i],field[i+W]+1);
            }
        }
        double dist(double u,double v,int label){
            if(u<0||u>=W-1||v<0||v>=H-1)return 25;
            int i=(int)v*W+(int)u;
            double f=u-(int)u,g=v-(int)v;
            var a=map[label];
            return ((1-f)*a[i]+f*a[i+1])*(1-g)+((1-f)*a[i+W]+f*a[i+W+1])*g;
        }
    }
    record Floor(Room wing,int sign,int level,List<Sample> sites,Sample lamp){
        static Floor of(Tracker t,Room a,Room b){
            int sign=a.x()<b.x()?1:-1,y=b.h();
            var sites=new ArrayList<Sample>();
            int rock=0,timber=0;
            for(var e:t.events.values()){
                if(e.y()!=y||e.x()<a.x()||e.x()>=a.x()+a.w()||e.z()<a.z()||e.z()>=a.z()+a.d())continue;
                int type=e.block().equals("stone_bricks")?EDGE:e.view().equals("deck")?BOARD:-1;
                if(type<0)continue;
                if(type==EDGE)rock++;else timber++;
                sites.add(new Sample(e.x()+.5,y+1,e.z()+.5,type));
            }
            if(rock<a.w()+a.d()||timber<a.w()*a.d()/4)return null;
            var rail=t.events.values().stream().filter(e->e.view().equals("railing")&&sign*(e.x()+.5-b.x()-b.w()*.5)<0)
                .max(Comparator.comparingInt(Event::y)).orElse(null);
            if(rail==null)return null;
            return new Floor(a,sign,y+1,sites,new Sample(rail.x()+.5,y+2.3,b.z()+.5,LIGHT));
        }
        double loss(Pixels f,Scene.Pose p,int step){
            if(p.y()<level+.5||p.z()>=wing.z()||p.pitch()<-.25||p.pitch()>1.1||Math.abs(p.yaw())>1.38)return 100;
            var l=p.project(lamp.x,lamp.y,lamp.z);
            if(l[2]<1||l[0]<0||l[0]>W||l[1]<55||l[1]>H)return 100;
            double size=F*wing.w()/Math.hypot(p.x()-wing.x()-wing.w()/2.,p.z()-wing.z());
            if(size<60||size>315)return 100;
            double sum=0,weights=0;
            for(int i=0;i<sites.size();i+=step){
                var s=sites.get(i);var u=p.project(s.x,s.y,s.z);
                double d=u[2]<=0?25:f.dist(u[0],u[1],s.label);
                double weight=s.label==EDGE?1.6:1;
                sum+=weight*Math.min(12,d);weights+=weight;
            }
            return sum/weights+.115*Math.min(35,f.dist(l[0],l[1],LIGHT));
        }
        Match search(Tracker t,Pixels px){
            var world=new Scene.World(t.width,t.depth);
            var start=IntStream.range(0,19000).parallel().mapToObj(i->{
                var r=new SplittableRandom(i+7451L);
                double yaw=-sign*r.nextDouble(.07,1.21),pitch=r.nextDouble(-.06,.67);
                double dist=r.nextDouble(6,18),cx=wing.x()+wing.w()*.5,cz=wing.z()+r.nextDouble(.2,wing.d()*.55);
                var p=new Scene.Pose(cx-dist*Math.sin(yaw)+r.nextDouble(-1.5,1.5),level+r.nextDouble(2,9),cz-dist*Math.cos(yaw),yaw,pitch,F);
                return new Match(wing,p,loss(px,p,3));
            }).sorted(Comparator.comparingDouble(Match::loss)).limit(45).toList();
            return start.parallelStream().map(q->{
                var p=Scene.descend(world,q.pose,z->loss(px,z,1),1,false);
                return new Match(wing,p,loss(px,p,1));
            }).min(Comparator.comparingDouble(Match::loss)).orElseThrow();
        }
    }
    static byte[] median(List<Frame> clip,int at,int count){
        return Grow.median(clip.subList(at,at+count).stream().map(Frame::rgb).toList());
    }
    static void analyze(Tracker t,List<Frame> clip,boolean debug){
        if(clip.size()<15||t.events.values().stream().noneMatch(e->e.view().equals("deck")))return;
        Room bridge=t.rooms.stream().filter(Room::bridge).findFirst().orElse(null);
        if(bridge==null)return;
        var px=new Pixels(median(clip,0,3));
        if(px.lamps<4)return;
        for(var room:t.rooms)if(!room.bridge()&&room.h()>bridge.h()+2){
            var u=new Upper(t,clip,room,bridge.h()+1,debug);
            if(u.facade(px))return;
        }
        var fits=new ArrayList<Match>();
        for(var a:t.rooms)if(!a.bridge()&&a.h()>bridge.h()+2){
            var floor=Floor.of(t,a,bridge);
            if(floor==null)continue;
            var fit=floor.search(t,px);
            fits.add(fit);
            if(debug)System.out.printf(Locale.ROOT,"Candidate %d %.2f at %.2f %.2f %.2f yaw %.1f pitch %.1f lamps %d%n",a.x(),fit.loss,fit.pose.x(),fit.pose.y(),fit.pose.z(),Math.toDegrees(fit.pose.yaw()),Math.toDegrees(fit.pose.pitch()),px.lamps);
        }
        fits.sort(Comparator.comparingDouble(Match::loss));
        if(fits.isEmpty()||fits.getFirst().loss>.47||fits.size()>1&&fits.get(1).loss<fits.getFirst().loss*1.35)return;
        var best=fits.getFirst();
        var self=new Upper(t,clip,best.room,bridge.h()+1,debug);
        self.oblique(Floor.of(t,best.room,bridge),px,best);
    }
// Validate a colour fit using transitions on both sides of mapped deck edges.
    static double boundary(Scene.Pose p,Floor floor,Pixels px){
        var a=floor.wing;double score=0;int count=0;
        for(int i=1;i<a.w()-1;i++)for(int j=1;j<a.d()-1;j++){
            if(i!=1&&i!=a.w()-2&&j!=1&&j!=a.d()-2)continue;
            int dx=i==1?-1:i==a.w()-2?1:0,dz=j==1?-1:j==a.d()-2?1:0;
            if(dx!=0)dz=0;
            for(double t:new double[]{.23,.43,.72}){
                var q=p.project(a.x()+i+.5+t*dx,floor.level,a.z()+j+.5+t*dz);
                if(q[2]<=1)return 50;
                score+=Math.min(8,px.dist(q[0],q[1],t<.5?BOARD:EDGE));count++;
            }
        }
        return score/Math.max(1,count);
    }
    final Tracker tr;
    final List<Frame> clip;
    final Room a;
    final int base,top,outer,inner,front,back;
    final String post,planks;
    final boolean debug;
    Upper(Tracker t,List<Frame> clip,Room room,int level,boolean debug){
        this.tr=t;this.clip=clip;a=room;base=level;top=a.y()+a.h()-1;
        outer=a.x()<t.width/2?a.x():a.x()+a.w()-1;inner=2*a.x()+a.w()-1-outer;
        front=a.z();back=front+a.d()-1;
        post=t.prop("posts","oak");planks=post+"_planks";this.debug=debug;
    }
    static final int TRIM=5,SHUTTER=6,SLOPE=8,SUNLIT=9;
    static boolean matches(int type,int r,int g,int b){
        boolean warm=r>g+19&&g>b+19;
        return switch(type){
            case TRUNK->warm&&r>73&&g<175&&b<119;
            case SUNLIT->warm&&r>88&&g<217&&b<151&&r-b>=66;
            case BOARD->warm&&r>102&&g<193;
            case OAK->warm&&r>173&&g>134&&b>55;
            case TRIM->r>93&&Math.abs(r-g)<34&&Math.abs(g-b)<38&&Math.abs(r-b)<60&&b<218;
            case LIGHT->r>=252&&g>223&&b<215;
            case SHUTTER->r>92&&r>g+28&&g>b+21&&g<157;

            case SLOPE->r>66&&r>g+12&&g>b+11&&g<149&&b<92;
            default->false;
        };
    }
    static double fraction(byte[] data,int u,int v,int radius,int type){
        if(u<radius||v<radius||u>=W-radius||v>=H-radius)return 0;
        int count=0;
        for(int j=v-radius;j<=v+radius;j++)for(int i=u-radius;i<=u+radius;i++){
            int k=(j*W+i)*3;
            if(matches(type,data[k]&255,data[k+1]&255,data[k+2]&255))count++;
        }
        return count/Math.pow(2*radius+1,2);
    }
    interface Path2 {double[] at(int i);}
    boolean watch(Site s,String block,String view,int kind,Path2 path,int start,int end,boolean requireChange){
        if(end-start<3)return false;
        double threshold=switch(kind){case LIGHT->.14;case SHUTTER->.41;case TRIM->.63;case TRUNK->.53;default->.61;};
        int radius=kind==LIGHT?3:2;
        var previous=tr.events.get(s);
        if(previous!=null){
            if(previous.frame()<clip.getFirst().n()&&previous.block().equals(block)&&previous.view().equals(view))
                tr.trails.add(Trail.upper(s,block,view,clip,path,kind,threshold,radius,start,end));
            return false;
        }
        int run=0,first=-1,good=0,last=-1,miss=0;double sum=0;
        int gap=0;
        for(int i=start;i<end;i++){
            var uv=path.at(i);
            if(uv[2]<1||uv[0]<radius||uv[0]>=W-radius||uv[1]<radius||uv[1]>=H-radius)return false;
            double val=fraction(clip.get(i).rgb(),round(uv[0]),round(uv[1]),radius,kind);
            if(val>=threshold){
                if(gap>=2){first=-1;run=good=0;sum=0;}
                gap=0;run++;good++;last=i;sum+=val;
                if(run>=3&&first<0)first=i-2;
            }else{if(val<threshold*.42)miss++;run=0;gap++;}
        }
        if(first<0||last<end-3||good<3||good<.53*(end-first))return false;
        boolean changed=miss>=2&&first>=start+2&&fraction(clip.get(start).rgb(),round(path.at(start)[0]),round(path.at(start)[1]),radius,kind)<threshold;
        // A background post can line up with the final beam. Without a supported
        // endpoint, record only later visibility, not a spurious construction time.
        if(view.equals("beam")&&changed){
            int edgeA=Integer.MAX_VALUE,edgeB=Integer.MAX_VALUE;
            boolean across=block.contains("axis=x");
            for(var e:tr.events.values())if(e.view().equals("post")&&e.frame()>=clip.get(start).n()
                &&(across?e.z()==s.z():e.x()==s.x())){
                int d=across?e.x()-s.x():e.z()-s.z();
                if(d<0)edgeA=Math.min(edgeA,e.frame());
                if(d>0)edgeB=Math.min(edgeB,e.frame());
            }
            if(Math.max(edgeA,edgeB)>clip.get(first).n()){
                first=last;changed=false;requireChange=false;
            }
        }
        if(requireChange&&!changed)return false;
        var uv=path.at(first);
        int frame=clip.get(first).n();
        tr.trails.add(Trail.upper(s,block,view,clip,path,kind,threshold,radius,start,end));
        tr.record(s,new Event(frame,s.x(),s.y(),s.z(),block,view,round(uv[0]),round(uv[1]),good*3,"place",
            changed?"observed":"seen",(int)Math.clamp(36+sum/good*43+Math.min(9,good/2.),38,89),changed?clip.get(first-2).n():0));
        return true;
    }
    static double[] mix(double[] p,double[] q,double t){
        return new double[]{p[0]+(q[0]-p[0])*t,p[1]+(q[1]-p[1])*t,p[2]+(q[2]-p[2])*t};
    }
    Path2 path(Scene.Pose p,Scene.Pose q,double x,double y,double z){
        var u=p.project(x,y,z);var v=q.project(x,y,z);
        return i->mix(u,v,i/(clip.size()-1.));
    }
    double beamCost(Scene.Pose p,Pixels image){
        double sum=0;int count=0;
        for(int x=a.x();x<a.x()+a.w();x++){
            for(double offset:new double[]{.22,.72}){
                var uv=p.project(x+offset,top+.58,front);
                if(uv[2]<1)return 100;
                sum+=Math.min(14,image.dist(uv[0],uv[1],TRUNK));count++;
            }
        }
        for(int z=front;z<=back;z++){
            var uv=p.project(inner+(inner==a.x()?0:1),top+.6,z+.5);
            if(uv[2]<1)return 100;
            sum+=Math.min(14,image.dist(uv[0],uv[1],TRUNK));count++;
        }
        for(int x:new int[]{inner,outer})for(int y=base;y<=top;y++){
            var uv=p.project(x+.5,y+.5,front);
            sum+=Math.min(14,image.dist(uv[0],uv[1],TRUNK));count++;
        }
        return sum/count;
    }
    // A small yaw error can move a whole post width at the far corner.
    // Search across the projected width, requiring a continuous vertical
    // response in the framing view and an exposed outer silhouette.
    void columns(Scene.Pose p,Pixels frame,int end){
        for(int x:new int[]{inner,outer}){
            int sign=x==outer?(outer<inner?-1:1):0;
            var left=p.project(x,base+1.5,front);
            var right=p.project(x+1,base+1.5,front);
            double w=Math.abs(left[0]-right[0]);
            if(w<5||w>55)continue;
            double best=.74;
            int shift=0;
            int limit=(int)Math.ceil(w*(sign==0?.46:1.12));
            for(int d=-limit;d<=limit;d++){
                double score=0;
                for(int row=base;row<=top;row++){
                    var pt=p.project(x+.5,row+.5,front);
                    int u=round(pt[0])+d,v=round(pt[1]);
                    score+=fraction(frame.rgb,u,v,2,TRUNK);
                    if(sign!=0)score-=.52*fraction(frame.rgb,u+sign*round(.83*w),v,2,TRUNK);
                }
                score=score/(top-base+1)-.09*Math.abs(d)/w;
                if(score>best){best=score;shift=d;}
            }
            if(best<=.74)continue;
            if(debug)System.out.println("Column "+x+" correction "+shift+" score "+best);
            for(int y=base;y<=top;y++){
                var uv=p.project(x+.5,y+.5,front);
                uv[0]+=shift;
                var site=new Site(x,y,front);
                if(!watch(site,post+"_log","post",TRUNK,_->uv,0,end,true)
                    &&!watch(site,post+"_log","post",BOARD,_->uv,0,end,true)&&!tr.events.containsKey(site))
                    tr.trails.add(Trail.upper(site,post+"_log","post-candidate",clip,_->uv,SUNLIT,.72,3,0,end));
            }
        }
    }
    void oblique(Floor floor,Pixels start,Match fit){
        int n=clip.size();
        var world=new Scene.World(tr.width,tr.depth);
        Scene.Pose p=Scene.descend(world,fit.pose,z->floor.loss(start,z,1)+boundary(z,floor,start)*.8,.25,false);
        // A separate frame must still explain the floor under the same camera.
        var check=new Pixels(median(clip,3,3));
        double test=floor.loss(check,p,1)+boundary(p,floor,check);
        if(debug)System.out.printf(Locale.ROOT,"Validation %.2f boundary %.2f%n",test,boundary(p,floor,start));
        if(test>3.1||boundary(p,floor,start)>1.3)return;
        // As the camera moves, align the rim of the new beam and the original lamp.
        int moment=n/2;
        var mid=new Pixels(median(clip,moment-1,3));
        var late=new Pixels(median(clip,n-5,4));
        var lamp=floor.lamp;
        Scene.Pose q=Scene.descend(world,p,z->{
            var l=z.project(lamp.x,lamp.y,lamp.z);
            double motion=Math.hypot(z.x()-p.x(),z.z()-p.z())+Math.abs(z.y()-p.y());
            return beamCost(z,late)+.32*late.dist(l[0],l[1],LIGHT)+.3*motion;
        },.4,false);
        if(debug)System.out.println("Fit "+p+" end "+q+" beam "+beamCost(q,late)+" mid "+beamCost(p,mid));
        if(beamCost(q,late)>2.7&&beamCost(p,mid)>2.7)return;
        if(beamCost(p,mid)<beamCost(q,late))q=p;
        int old=tr.events.size();
        int side=inner==a.x()?0:1;
        if(beamCost(p,mid)<2.7)columns(p,mid,Math.min(n,moment+2));
        for(int x:new int[]{inner,outer}){
            for(int z=front;z<=back;z++){
                if(z!=front&&z!=back&&z!=front+a.d()/2)continue;
                if(z>front&&x==outer&&beamCost(p,mid)<1)continue;
                for(int y=base;y<=top;y++){
                    var target=path(p,q,x+.5,y+.53,z+(z==front?.12:.38));
                    watch(new Site(x,y,z),post+"_log","post",TRUNK,target,0,z>front?Math.min(n,Math.max(6,n*3/4)):n,true);
                }
            }
        }
        for(int x=a.x()+1;x<a.x()+a.w()-1;x++)
            watch(new Site(x,top,front),post+"_log[axis=x]","beam",TRUNK,path(p,q,x+.5,top+.5,front),0,n,true);
        for(int z=front+1;z<back;z++)if(z!=front+a.d()/2)
            watch(new Site(inner,top,z),post+"_log[axis=z]","beam",TRUNK,path(p,q,inner+side,top+.56,z+.5),0,n,true);
        if(tr.events.size()==old)return;
        for(var x:tr.events.values().stream().filter(e->e.view().equals("railing")).map(Event::x).distinct().toList()){
            int z=(int)lamp.z;
            watch(new Site(x,base+1,z),"lantern","light",LIGHT,path(p,q,x+.5,lamp.y,z+.5),0,n,false);
        }
        for(int x=a.x()+1;x<a.x()+a.w()-1;x++){
            for(int y=1;y<3;y++)if(x==a.x()+1||x==a.x()+a.w()-2)
                watch(new Site(x,y,front-1),Finish.trap(tr.prop("shutterWood","spruce"),"north"),"shutter",SHUTTER,path(p,q,x+.5,y+.5,front-.16),0,n,false);
            for(int y=base;y<top;y++)if(y!=base+1||Math.abs(x-(a.x()+a.w()/2))>1)
                if(y!=base||x!=a.x()+a.w()/2)
                    watch(new Site(x,y,front),planks,"upper-wall",OAK,path(p,q,x+.5,y+.5,front),0,n,true);
        }
        if(beamCost(p,mid)<2.7){
            int cut=n*2/3;
            for(int x=a.x();x<a.x()+a.w();x++){
                boolean corner=x==inner||x==outer;
                for(int y=corner?base:top;y<=top;y++){
                    String id=post+"_log"+(corner?"":"[axis=x]");
                    watch(new Site(x,y,front),id,corner?"post":"beam",TRUNK,path(p,q,x+.5,y+.5,front),0,cut,true);
                }
            }
            for(int z=front+1;z<back;z++)if(z!=front+a.d()/2)
                watch(new Site(inner,top,z),post+"_log[axis=z]","beam",TRUNK,path(p,q,inner+side,top+.56,z+.5),0,cut,true);
        }
        // A distant wood surface can project through an open frame. Never keep
        // isolated responses from inside a side bay. Require agreement across
        // several neighbours and heights within that bay.
        if(beamCost(p,mid)<2.7)for(int bay=0;bay<2;bay++){
            int begin=bay==0?front:front+a.d()/2,stop=bay==0?front+a.d()/2:back;
            var candidates=new HashSet<Site>();
            for(int z=begin+1;z<stop;z++)for(int y=base;y<top;y++){
                var probe=path(p,q,inner+side,y+.5,z+.5);
                var site=new Site(inner,y,z);
                if(watch(site,planks,"upper-wall",OAK,probe,moment-2,n,true))candidates.add(site);
            }
            boolean coherent=candidates.size()>=stop-begin&&candidates.stream().map(Site::y).distinct().count()>=2;
            for(var cell:candidates){
                if(!coherent||candidates.stream().noneMatch(other->Math.abs(other.y()-cell.y())+Math.abs(other.z()-cell.z())==1))
                    tr.events.remove(cell);
            }
        }
        roofSide(p,q,side);
        save("deck perspective",old,p);
    }
    void roofSide(Scene.Pose p,Scene.Pose q,int side){
        int n=clip.size(),direction=side==0?1:-1;
        int run=a.w()/2;
        if(!a.roof().equals("gable")||run<2)return;
        var trial=new ArrayList<Event>();
        String facing=direction>0?"east":"west";
        // Require a newly visible continuous stone eave before searching higher courses.
        int x=inner-direction;
        for(int z=front;z<=back;z++){
            var site=new Site(x,top,z);
            if(watch(site,Finish.steps(tr.prop("rim","stone_brick"),facing,false),"roof",TRIM,
                path(p,q,x+side,top+.24,z+.5),0,n,true))trial.add(tr.events.get(site));
        }
        if(trial.size()<a.d()/2){
            for(var e:trial)tr.events.remove(new Site(e.x(),e.y(),e.z()));
            return;
        }
        // Refine the depth of the overhang against the paired stair silhouette.
        // Search only within one projected block, then require sustained changes.
        var last=median(clip,n-4,4);
        int center=a.x()+run;
        int bestOffset=0;double quality=0;
        var near=q.project(inner+.5,top+.5,front);
        int limit=(int)Math.min(23,F/Math.max(1,near[2]));
        for(int delta=-limit;delta<=limit;delta++){
            double score=0;
            for(int dx=-run-1;dx<=run+1;dx++){
                var uv=q.project(center+dx+.5,top+run+1-Math.abs(dx)+.3,front-1);
                int u=round(uv[0])+delta,v=round(uv[1]);
                score+=fraction(last,u,v,2,TRIM)-.25*fraction(last,u,v-round(F/uv[2]),2,TRIM);
            }
            if(score>quality){quality=score;bestOffset=delta;}
        }
        if(debug)System.out.println("Gable shift "+bestOffset+" rating "+quality);
        if(quality>(2*run+3)*.65)for(int dx=-run-1;dx<=run+1;dx++){
            int y=top+1+run-Math.abs(dx);
            var uv=q.project(center+dx+.5,y+.3,front-1);
            uv[0]+=bestOffset;
            String rim=tr.prop("rim","stone_brick");
            String mat=dx==0?rim+"_slab":Finish.steps(rim,dx<0?"east":"west",false);
            watch(new Site(center+dx,y,front-1),mat,"roof",TRIM,_->uv,0,n,true);
        }
        for(int dist=1;dist<=run;dist++){
            int u=x+direction*dist;
            for(int z=front;z<=back;z++)
                watch(new Site(u,top+dist,z),Finish.steps(tr.prop("slope","spruce"),facing,false),"roof",SLOPE,
                    path(p,q,u+side,top+dist+.29,z+.5),0,n,true);
        }
    }
    void save(String kind,int before,Scene.Pose pose){
        int count=tr.events.size()-before;
        if(debug)System.out.println(kind+" wing="+a.x()+" added "+count);
        if(count==0)return;
        var o=new com.google.gson.JsonObject();
        o.addProperty("view",kind);o.addProperty("wingX",a.x());o.addProperty("from",clip.getFirst().n());
        o.addProperty("to",clip.getLast().n());o.addProperty("added",count);
        if(pose!=null)o.add("pose",new com.google.gson.Gson().toJsonTree(pose));
        tr.localViews.add(o);
        tr.note.accept("Aligned "+kind+" at "+clip.getFirst().n()/30+" s. Added "+count+" positions.");
    }
/** Near-frontal planar registration. The two outer columns and transverse beam
     * define the pixel pitch. The entrance lights disambiguate left and right. */
    record Face(double mid,double foot,double scale,int sign) {
        double[] point(double column,double row){return new double[]{mid+column*scale,foot-row*scale,1};}
        Path2 probe(double column,double row){var p=point(column,row);return _->p;}
    }
    boolean facade(Pixels px){
        int courses=top-base+1,n=clip.size();
        if(courses<3||courses>8||a.w()<5||a.w()>17)return false;
        int sign=inner==a.x()?-1:1;
        Face best=null;double bestScore=.84;
        // A horizontal run of timber supported by wood at both ends, with a stone sill.
        for(int y=15;y<H-50;y++){
            int left=-1,last=-1;
            for(int x=0;x<W;x++){
                int k=(y*W+x)*3;int r=px.rgb[k]&255,g=px.rgb[k+1]&255,b=px.rgb[k+2]&255;
                if(r>g+15&&g>b+19&&r>79){
                    if(left<0)left=x;last=x;
                }
                if(left<0||x-last<=3)continue;
                int span=last-left+1,mid=(last+left)/2;
                left=-1;
                if(span<110||span>W*.8||Math.abs(mid-W*.5)>W*.09)continue;
                double pitch=span/(double)a.w();
                if(pitch<11||pitch>44)continue;
                for(int foot=round(y+(courses-1.16)*pitch);foot<Math.min(H-9,y+(courses+.15)*pitch);foot++){
                    double value=0;
                    for(int col=0;col<a.w();col++){
                        double u=mid+pitch*(col+.5-a.w()/2.);
                        value+=fraction(px.rgb,round(u),round(foot+pitch*.23),2,TRIM);
                        value+=fraction(px.rgb,round(u),round(foot-(courses-.52)*pitch),2,TRUNK);
                    }
                    for(int side:new int[]{-1,1})for(int row=0;row<courses;row++){
                        int u=round(mid+side*pitch*(a.w()*.5-.5));
                        value+=fraction(px.rgb,u,round(foot-(row+.5)*pitch),2,TRUNK);
                    }
                    value/=(2*a.w()+2*courses);
                    if(value<=bestScore)continue;
                    // Bright sky alone is not an entrance light: require a warm core over masonry.
                    int lights=0;
                    for(int u=round(mid+sign*pitch*(a.w()*.5+.35));u>5&&u<W-5;u+=sign){
                        for(int v=round(foot-pitch*1.94);v<foot-pitch*.87;v++){
                            if(fraction(px.rgb,u,v,3,LIGHT)>.16&&fraction(px.rgb,u,v+round(.64*pitch),3,TRIM)>.32){
                                lights++;u+=sign*round(pitch*1.1);break;
                            }
                        }
                    }
                    if(lights<2)continue;
                    best=new Face(mid,foot,pitch,sign);bestScore=value;
                }
            }
        }
        if(best==null)return false;
        var face=best;
        var later=median(clip,n-5,4);
        int posts=0;
        for(int side:new int[]{-1,1})for(int k=0;k<courses-1;k++){
            var uv=face.point(side*(a.w()*.5-.5),k+.5);
            if(fraction(later,round(uv[0]),round(uv[1]),2,TRUNK)>.45)posts++;
        }
        if(posts<2*(courses-2))return false;
        if(debug)System.out.println("Frontal "+face+" score "+bestScore);
        int old=tr.events.size(),center=a.w()/2;
        for(int i=0;i<a.w();i++){
            double column=i+.5-a.w()/2.;
            boolean corner=i==0||i==a.w()-1;
            for(int y=base;y<=top;y++){
                var site=new Site(a.x()+i,y,front);
                if(corner||y==top){
                    watch(site,post+"_log"+(corner?"":"[axis=x]"),corner?"post":"beam",TRUNK,face.probe(column,y-base+.5),0,n,false);
                }else{
                    // Exclude the central recess: half-height edges cannot establish a full block.
                    if(Math.abs(column)<1.25&&y==base+1)continue;
                    if(Math.abs(column)<.6&&y==base)continue;
                    watch(site,planks,"upper-wall",OAK,face.probe(column,y-base+.5),0,n,false);
                }
            }
            if(i==1||i==a.w()-2)for(int y=base-3;y<=base-2;y++)
                watch(new Site(a.x()+i,y,front-1),Finish.trap(tr.prop("shutterWood","spruce"),"north"),"shutter",SHUTTER,face.probe(column,y-base+.52),0,n,false);
        }
        if(!a.roof().equals("gable")||a.w()%2==0){save("front wall",old,null);return true;}
        double ratio=1/(1-face.scale/F),step=face.scale*ratio;
        double beamY=face.foot-courses*face.scale;
        // The border is one block nearer the camera than the front wall.
        double y0=H*.5+(beamY-H*.5)*ratio;
        int count=0;
        for(int i=1;i<=center+1;i++)for(int side:new int[]{-1,1}){
            int u=round(face.mid+side*step*i),v=round(y0-(center-i+.28)*step);
            if(fraction(later,u,v,3,TRIM)>.5)count++;
        }
        if(debug)System.out.println("Front trim matches "+count+" / "+(2*center+2));
        if(count>=center+2){
            String rim=tr.prop("rim","stone_brick");
            for(int dx=-center-1;dx<=center+1;dx++){
                int d=Math.abs(dx),x=a.x()+center+dx;
                int y=top+1+center-d;
                String dir=dx<0?"east":"west",opposite=dx<0?"west":"east";
                int u=round(face.mid+dx*step);
                int v=round(y0-(center-d+.28)*step);
                watch(new Site(x,y,front-1),d==0?rim+"_slab":Finish.steps(rim,dir,false),"roof",TRIM,_->new double[]{u,v,1},0,n,true);
                if(d<=center){
                    int underneath=round(y0-(center-d-.27)*step);
                    watch(new Site(x,y-1,front-1),Finish.steps(rim,opposite,true),"roof",TRIM,_->new double[]{u,underneath,1},0,n,true);
                }
                // The timber gable may be hidden by the border in the final view.
                for(int k=0;k<center-d;k++){
                    var point=face.probe(dx,courses+k+.4);
                    watch(new Site(x,top+1+k,front),planks,"gable",OAK,point,0,n/2,false);
                }
            }
        }
        save("front wall",old,null);
        return true;
    }
}
