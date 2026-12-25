package vidbuild;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.concurrent.TimeUnit;

/** Timestamped evidence. Local coordinates use the same measured footprint as the
 * structure generator. No event is synthesized from a missing observation. */
final class Tracker {
    static final Set<String> families=new HashSet<>(Details.EDGE);
    static {families.addAll(Details.WOOD);}
    static final int W=426,H=240,FPS=30, STONE=1,WOOD=2,GOLD=4,VIOLET=8,GRASS=16,DARK=32,PLANK=64,AMBER=128;
    record Site(int x,int y,int z){}
    /** Status is observed when the transition was watched, seen when a block was already there
     * after a cut, and confirmed when a separate shot agrees. Uncertain blocks are listed apart. */
    record Event(int frame,int x,int y,int z,String block,String view,int u,int v,int support,String action,String status,int confidence,int early){
        Event(int frame,int x,int y,int z,String block,String view,int u,int v,int support){this(frame,x,y,z,block,view,u,v,support,"place","observed",50,frame);}
        Event status(String s,int c){return new Event(frame,x,y,z,block,view,u,v,support,action,s,c,early);}
    }
    record Frame(int n,byte[] mask,byte[] rgb){
        Frame(int n,byte[] mask){this(n,mask,null);}
        int count(int x,int y,int r,int bit){
            if(x<r||x>=W-r||y<r||y>=H-r)return 0;
            int sum=0;
            for(int j=y-r;j<=y+r;j++)for(int i=x-r;i<=x+r;i++)if((mask[j*W+i]&bit)!=0)sum++;
            return sum;
        }
        int pct(int x,int y,int r,int bit){int s=2*r+1;return count(x,y,r,bit)*100/(s*s);}
        int area(int bit,int l,int t,int r,int b){
            int sum=0;
            for(int y=t;y<b;y+=2)for(int x=l;x<r;x+=2)if((mask[y*W+x]&bit)!=0)sum++;
            return sum*4;
        }
    }
    static int kind(int r,int g,int b){
        int bit=0;
        if(r>106&&Math.abs(r-g)<37&&Math.abs(g-b)<40&&Math.abs(r-b)<54&&r<246)bit|=STONE;
        if(r>96&&r>g+28&&g>b+22&&g<169&&b<107)bit|=WOOD;
        if(r>201&&g>148&&b<104&&g>b+81)bit|=GOLD;
        if(b>g+9&&r>g+4&&b>=r&&g<111&&b<171)bit|=VIOLET;
        if(g>r+7&&g>b+18&&g>43)bit|=GRASS;
        if(g<75&&b<105&&r<108)bit|=DARK;
        if(r>=130&&r<208&&r-g>39&&g>73&&g<143&&b<74&&b>24&&g-b>32)bit|=PLANK;
        if(r>127&&r>g+20&&g>b+32&&g>80)bit|=AMBER;
        return bit;
    }
    static Frame decode(int n,byte[] data){
        var a=new byte[W*H];
        for(int i=0,j=0;i<a.length;i++)a[i]=(byte)kind(data[j++]&255,data[j++]&255,data[j++]&255);
        return new Frame(n,a,n%3==0?data.clone():null);
    }
    final Map<Site,Event> events=new LinkedHashMap<>();
    /** Earlier placements and removals at coordinates that later changed. */
    final List<Event> history=new ArrayList<>();
    final Map<Site,Event> uncertain=new LinkedHashMap<>();
    final JsonArray cameras=new JsonArray();
    final JsonArray localViews=new JsonArray();
    final List<Trail> trails=new ArrayList<>();
    Consumer<String> note=_->{};
    int registered,skipped;
    final JsonObject root,detail;
    final Set<Site> perimeter=new LinkedHashSet<>(),floor=new LinkedHashSet<>();
    final List<Finish.Room> rooms=new ArrayList<>();
    final int width,depth;
    int frames,shots;
    final boolean debug=Boolean.getBoolean("vidbuild.trace");
    Tracker(JsonObject json){
        root=json;detail=json.getAsJsonObject("details");
        int w=0,d=0;
        for(var el:root.getAsJsonArray("parts")){
            var a=new Finish.Room(el.getAsJsonObject());
            rooms.add(a);w=Math.max(w,a.x()+a.w());d=Math.max(d,a.z()+a.d());
            for(int i=0;i<a.w();i++)for(int j=0;j<a.d();j++)
                (i==0||j==0||i==a.w()-1||j==a.d()-1?perimeter:floor).add(new Site(a.x()+i,-1,a.z()+j));
        }
        width=w;depth=d;
    }
    String prop(String k,String def){return detail!=null&&detail.has(k)?detail.get(k).getAsString():def;}
    static String track(Path file,String json,Consumer<String> progress)throws Exception{
        var root=JsonParser.parseString(json).getAsJsonObject();
        if(!root.has("measured")||!root.get("measured").getAsBoolean())return json;
        Tracker tr=new Tracker(root);
        progress.accept("Tracking changes across video frames locally…");
        tr.note=progress;
        tr.read(file,progress);
        tr.finish();
        try{return Review.run(file,root.deepCopy(),tr.trails,progress);}
        catch(IOException e){
            progress.accept("Native frame review incomplete. Showing the initial timeline. "+e.getMessage());
            return root.toString();
        }
    }
    void finish(){
        var tr=this;
        var trace=new JsonObject();
        trace.addProperty("frames",tr.frames);trace.addProperty("shots",tr.shots);
        trace.addProperty("fps",FPS);
        var ordered=new ArrayList<>(tr.history);ordered.addAll(tr.events.values());ordered.sort(Comparator.comparingInt(Event::frame));
        tr.uncertain.keySet().removeAll(tr.events.keySet());
        trace.add("uncertain",new Gson().toJsonTree(new ArrayList<>(tr.uncertain.values())));
        trace.add("cameras",tr.cameras);
        trace.add("localViews",tr.localViews);
        trace.addProperty("registeredShots",tr.registered);trace.addProperty("unregisteredShots",tr.skipped);
        trace.add("events",new Gson().toJsonTree(ordered));root.add("tracking",trace);
        note.accept(ordered.size()+" proposed changes. Full camera fits "+tr.registered+"/"+(tr.registered+tr.skipped)+". Local upper views "+tr.localViews.size()+".");
    }
    void read(Path file,Consumer<String> progress)throws Exception{
        var p=new ProcessBuilder(Tools.command("ffmpeg"),"-v","error","-nostdin","-protocol_whitelist","file",
            "-format_whitelist","mov,matroska,webm,avi","-i",file.toAbsolutePath().toString(),"-map","0:V:0",
            "-vf","fps=30,scale=426:240:force_original_aspect_ratio=decrease,pad=426:240:(ow-iw)/2:(oh-ih)/2",
            "-an","-pix_fmt","rgb24","-f","rawvideo","pipe:1").redirectError(ProcessBuilder.Redirect.DISCARD).start();
        var timeout=Thread.ofPlatform().daemon().start(()->{try{if(!p.waitFor(2400,TimeUnit.SECONDS))p.destroyForcibly();}catch(InterruptedException ignored){}});
        try(var in=new BufferedInputStream(p.getInputStream(),262144)){
            byte[] rgb=new byte[W*H*3],prev=new byte[rgb.length];
            var shot=new ArrayList<Frame>();
            while(true){
                int read=in.readNBytes(rgb,0,rgb.length);
                if(read==0)break;
                if(read!=rgb.length||frames>54000)throw new IOException("Invalid frame or video exceeds tracking limit");
                int diff=0,samples=0;
                for(int i=0;i<rgb.length;i+=3*13){
                    int sum=0;for(int j=i;j<i+3;j++)sum+=Math.abs((rgb[j]&255)-(prev[j]&255));
                    if(sum>128)diff++;samples++;
                }
                if(shot.size()>=1100||diff>samples*.22){
                    process(shot);shot.clear();
                }
                shot.add(decode(frames++,rgb));
                var t=prev;prev=rgb;rgb=t;
                if(frames%1800==0)progress.accept("Tracked "+frames/FPS+" seconds of video…");
            }
            process(shot);
            if(p.waitFor()!=0||frames==0)throw new IOException("Frame decode failed");
        }finally{timeout.interrupt();p.destroyForcibly();}
    }
    void process(List<Frame> seq){
        if(seq.size()<10)return;
        shots++;
        Frame f=seq.get(seq.size()-3);
        int before=events.size();
        if(f.area(GRASS,0,30,W,H)>19000&&events.keySet().stream().filter(s->s.y==-1).count()<perimeter.size())ground(seq);
        special(seq);
        if(!solved)space(seq,false);
        Upper.analyze(this,seq.stream().filter(sample->sample.rgb()!=null).toList(),debug);
        solved=false;
        if(debug)System.out.printf(Locale.ROOT,"%d-%d %.1fs: %d changes | grass %d stone %d wood %d gold %d purple %d%n",seq.getFirst().n,f.n+2,f.n/30.,events.size()-before,f.area(GRASS,0,30,W,H),f.area(STONE,0,30,W,H),f.area(WOOD,0,30,W,H),f.area(GOLD,0,30,W,H),f.area(VIOLET,0,30,W,H));
    }
    // Back-project a site onto a stationary or slowly changing camera.
    interface Probe { int[] at(int index); }
    void follow(List<Frame> seq,Site site,String id,String view,int bit,int threshold,int radius,Probe probe){
        if(events.containsKey(site))return;
        int size=seq.size(),good=0,run=0,prior=0,last=-1;
        for(int i=0;i<size;i++){
            int[] pt=probe.at(i);
            int pct=seq.get(i).pct(pt[0],pt[1],radius,bit);
            if(pct>=threshold){
                if(++run>=4&&prior>=3){good++;last=i;}
            }else{
                if(pct<threshold/2)prior++;
                run=0;
            }
        }
        if(good<2||last<size-9)return;
        // Earliest persistent transition which survives to the last clear view.
        int start=last;
        for(int i=last-1,gap=0;i>=0;i--){
            int[] pt=probe.at(i);
            if(seq.get(i).pct(pt[0],pt[1],radius,bit)>=threshold){
                if(gap>3)break;
                start=i;gap=0;
            }else gap++;
        }
        int blank=0;
        for(int i=0;i<start;i++){
            int[] pt=probe.at(i);
            if(seq.get(i).pct(pt[0],pt[1],radius,bit)<threshold/2)blank++;
        }
        if(blank<3||start<3||last-start<4)return;
        // Ignore already-present patches briefly covered by the builder.
        int initial=0;
        for(int i=0;i<Math.min(5,size);i++){
            int[] pt=probe.at(i);
            if(seq.get(i).pct(pt[0],pt[1],radius,bit)>=threshold)initial++;
        }
        if(initial>=4)return;
        int[] pt=probe.at(start);
        events.put(site,new Event(seq.get(start).n,site.x,site.y,site.z,id,view,pt[0],pt[1],last-start+1));
        trails.add(Trail.mask(site,id,view,seq,probe,bit,threshold,radius));
    }
    static int round(double x){return (int)Math.round(x);}
    record Camera(double far,double near,double back,double front,double cx){
        int[] project(Site site,int w,int d){
            double s=(site.z+.5)/d;
            double k=(1-s)*near+s*far;
            double pitch=near*far/k;
            return new int[]{round(cx+(site.x+.5-w*.5)*pitch),round((front*near*(1-s)+back*far*s)/k)};
        }
        Camera shift(int axis,double v){
            return new Camera(far+(axis==0?v:0),near+(axis==1?v:0),back+(axis==2?v:0),front+(axis==3?v:0),cx+(axis==4?v:0));
        }
    }
    double score(Camera cam,Frame f){
        double sum=0;
        for(Site s:perimeter){
            int[] pt=cam.project(s,width,depth);
            sum+=f.pct(pt[0],pt[1],2,STONE);
        }
        return sum/perimeter.size();
    }
    Camera refine(Frame f,Camera cam){
        double val=score(cam,f);
        for(double step:new double[]{2,1,.5})for(int a=0;a<5;a++){
            Camera best=cam;
            for(double dir:new double[]{-1,1}){
                Camera candidate=cam.shift(a,dir*step*(a<2?.14:1));
                double v=score(candidate,f);
                if(v>val){val=v;best=candidate;}
            }
            cam=best;
        }
        return cam;
    }
    Camera grid;
    void ground(List<Frame> seq){
        if(width<5||depth<5||width>45||depth>35)return;
        int n=seq.size();
        if(grid==null){
            for(int i=0;i<n;i+=10){
                Frame f=seq.get(i);
                var img=new java.awt.image.BufferedImage(W,H,java.awt.image.BufferedImage.TYPE_INT_RGB);
                for(int k=0;k<W*H;k++)if((f.mask[k]&GRASS)!=0)img.setRGB(k%W,k/W,0x00cc00);
                var boxes=Survey.rooms(img);
                var fit=Survey.fit(boxes,f.n/30.);
                if(fit==null||boxes.size()!=rooms.size())continue;
                var a=boxes.getFirst();
                var b=rooms.getFirst();
                double pitch=(a.w()/(b.w()-2.)+a.h()/(b.d()-2.))*.5;
                double y0=a.bottom()+(b.z()+1)*pitch;
                grid=new Camera(pitch,pitch,y0-depth*pitch,y0,a.left()+(width*.5-b.x()-1)*pitch);
                if(debug)System.out.println("Seed "+grid);
                break;
            }
        }
        if(grid==null)return;
        var cams=new Camera[n];
        double best=0;
        List<Frame> raised=null;
        for(int i=0;i<n;i+=4){
            Frame f=seq.get(i);
            Camera fit=refine(f,grid);
            double v=score(fit,f);
            if(best>86&&v<51){
                while(i>0&&score(grid,seq.get(i-1))<51)i--;
                if(i>0&&n-i>40)raised=seq.subList(i,n);
                n=i;seq=seq.subList(0,n);break;
            }
            if(v>65){grid=fit;best=Math.max(best,v);}
            Arrays.fill(cams,i,Math.min(i+4,n),grid);
        }
        if(debug)System.out.println("Fit "+best+" "+grid+" n="+n);
        if(best<82){if(raised!=null)walls(raised);return;}
        int first=0;
        while(first<n-1&&score(cams[first],seq.get(first))<75)first++;
        for(int i=0;i<first;i++)cams[i]=cams[first];
        for(Site s:perimeter)follow(seq,s,"stone_bricks","foundation",STONE,60,2,i->cams[i].project(s,width,depth));
        for(Site s:floor)follow(seq,s,prop("deck","spruce")+"_planks","floor",PLANK,55,3,i->cams[i].project(s,width,depth));
        // The solver needs the foundation recorded above as its reference geometry.
        // The rim fit then adds top courses the solver left open. Neither replaces the other.
        if(raised!=null){space(raised,true);walls(raised);}
    }
    boolean solved;
    Scene.World known;
    /** World material codes. Index zero is air. */
    String[] names(){return new String[]{"","stone_bricks",prop("deck","spruce")+"_planks"};}
    /** Locate the camera in world space and explain the shot with blocks. A camera that could
     * equally be elsewhere, such as the mirrored side of a symmetrical build, is refused. */
    boolean space(List<Frame> seq,boolean early){
        solved=true;
        var clip=seq.stream().filter(f->f.rgb!=null).toList();
        if(clip.size()<2*Solver.SPAN||width<5||depth<5||width>45||depth>35)return false;
        if(known==null){
            known=new Scene.World(width,depth);
            for(var e:events.values())if(e.y==-1)known.set(e.x,-1,e.z,e.view.equals("floor")?2:1);
        }
        int base=0;for(byte b:known.cell)if(b!=0)base++;
        if(base<perimeter.size()){known=null;return false;}
        // Occupied positions from oriented-block detectors take part in occlusion with their own colours.
        for(var e:events.values())if(e.y>=0&&e.block.contains("[")&&known.get(e.x,e.y,e.z)==0)
            known.set(e.x,e.y,e.z,e.view.equals("storage")?4:e.view.equals("railing")?5:3);
        // Only accepted blocks may locate the camera. Uncertain ones would end up supporting themselves.
        var hint=known.copy();
        for(var e:events.values())if(e.y>=0&&(e.view.equals("voxel")||e.view.equals("wall-rim"))&&hint.get(e.x,e.y,e.z)==0)hint.set(e.x,e.y,e.z,Math.max(1,List.of(names()).indexOf(e.block)));
        var fit=Solver.register(hint,width,depth,Grow.median(clip.subList(0,3).stream().map(Frame::rgb).toList()));
        var info=new JsonObject();
        info.addProperty("from",seq.getFirst().n);info.addProperty("to",seq.getLast().n);
        info.addProperty("cost",Math.round(fit.cost()));info.addProperty("rivalRatio",Math.round(fit.ratio()*1000)/1000.);
        boolean found=fit.distinct();
        if(found&&!early){
            // A later view has no solved geometry of its own, so a separate search one second on must land in the same place.
            var again=Solver.register(hint,width,depth,Grow.median(clip.subList(Solver.SPAN,Solver.SPAN+3).stream().map(Frame::rgb).toList()));
            found=again.near(fit);info.addProperty("repeatable",found);
        }
        info.addProperty("registered",found);cameras.add(info);
        if(!found){skipped++;return false;}
        registered++;
        var p=fit.pose();
        for(var v:Map.of("x",p.x(),"y",p.y(),"z",p.z(),"yaw",Math.toDegrees(p.yaw()),"pitch",Math.toDegrees(p.pitch())).entrySet())info.addProperty(v.getKey(),Math.round(v.getValue()*1000)/1000.);
        if(!early){
            var agreed=Solver.confirm(clip.stream().map(Frame::rgb).toList(),hint,p,width,depth);int sure=0;
            for(var c:agreed){
                var site=new Site(c.x(),c.y(),c.z());var old=events.get(site);
                if(old!=null&&!old.block.contains("[")){if(!old.status.equals("confirmed"))sure++;events.put(site,old.status("confirmed",Math.min(98,old.confidence+10)));}
            }
            info.addProperty("confirmed",sure);
            if(debug)System.out.println("Second view confirmed "+sure);
            note.accept("A second view at "+seq.getFirst().n/FPS+" s supports "+sure+" blocks.");
            decks(clip,hint,p,info);
            return true;
        }
        note.accept("Located the camera at "+seq.getFirst().n/FPS+" s. Solving block positions…");
        var result=Solver.agree(clip.stream().map(Frame::rgb).toList(),clip.stream().mapToInt(Frame::n).toArray(),known,new int[]{1,2},p,width,depth);
        String[] names=names();
        for(var c:result.changes()){
            var site=new Site(c.cell().x(),c.cell().y(),c.cell().z());
            int sure=(int)Math.clamp(45+c.margin()/60+c.windows()*3,45,95);
            var e=new Event(c.frame(),site.x,site.y,site.z,names[c.id()],"voxel",Math.clamp(c.u(),0,W-1),Math.clamp(c.v(),0,H-1),c.windows()*Solver.SPAN*3,
                c.placed()?"place":"remove",c.watched()?"observed":"seen",sure,c.early());
            record(site,e);
            if(c.placed())trails.add(Trail.wall(site,e.block(),clip,result.poses(),p,c.id()));
        }
        for(var c:result.uncertain()){
            var site=new Site(c.cell().x(),c.cell().y(),c.cell().z());
            uncertain.put(site,new Event(c.frame(),site.x,site.y,site.z,names[c.id()],"voxel",Math.clamp(c.u(),0,W-1),Math.clamp(c.v(),0,H-1),c.windows()*Solver.SPAN*3,"place","uncertain",(int)Math.clamp(c.margin()/20,5,40),c.early()));
        }
        known=result.world();
        if(debug)System.out.println("Solved "+result.changes().size()+" changes, "+result.uncertain().size()+" uncertain, ratio "+fit.ratio());
        return true;
    }
    /** Record level floors laid during a registered later shot. */
    void decks(List<Frame> clip,Scene.World world,Scene.Pose pose,JsonObject info){
        String[] names=names();
        for(var deck:Level.find(clip.stream().map(Frame::rgb).toList(),clip.stream().mapToInt(Frame::n).toArray(),world,new int[]{1,2},pose,width,depth)){
            for(var b:deck.blocks()){
                var site=new Site(b.cell().x(),b.cell().y(),b.cell().z());
                record(site,new Event(b.frame(),site.x,site.y,site.z,names[b.id()],"deck",Math.clamp(b.u(),0,W-1),Math.clamp(b.v(),0,H-1),Math.max(5,b.pixels()),"place",b.watched()?"observed":"seen",(int)Math.clamp(30+60*b.share(),30,90),b.early()));
                known.set(site.x,site.y,site.z,b.id());
                trails.add(Trail.deck(site,names[b.id()],clip,deck));
            }
            for(var b:deck.weak()){
                var site=new Site(b.cell().x(),b.cell().y(),b.cell().z());
                trails.add(Trail.deck(site,names[b.id()],clip,deck));
                uncertain.putIfAbsent(site,new Event(b.frame(),site.x,site.y,site.z,names[b.id()],"deck",Math.clamp(b.u(),0,W-1),Math.clamp(b.v(),0,H-1),Math.max(5,b.pixels()),"place","uncertain",30,b.early()));
            }
            info.addProperty("deckLayer",deck.y());info.addProperty("deckBlocks",deck.blocks().size());
            note.accept("Found a floor on layer "+(deck.y()+2)+" with "+deck.blocks().size()+" blocks.");
        }
    }
    /** Keep the last placement per coordinate active and move superseded ones to history. */
    void record(Site site,Event e){
        var old=events.get(site);
        if(e.action.equals("remove")){
            if(old!=null){history.add(events.remove(site));history.add(e);}
            return;
        }
        if(old!=null){
            if(old.block.equals(e.block)){events.put(site,old.status("confirmed",Math.min(98,Math.max(old.confidence,e.confidence)+10)));return;}
            // A detector that recognises oriented blocks is more specific than a plain cube.
            if(old.block.contains("["))return;
            history.add(old);
            history.add(new Event(e.frame,old.x,old.y,old.z,old.block,old.view,e.u,e.v,e.support,"remove",e.status,e.confidence,e.early));
        }
        events.put(site,e);
    }
    // Fit the exposed upper rim of a newly raised wall independently of the floor view.
    void walls(List<Frame> seq){
        var end=seq.get(seq.size()-3);
        if(end.area(GRASS,0,0,W,60)<3800||end.area(STONE,0,50,W,215)<13500)return;
        int[] silhouette=bounds(end,STONE,12,61,414,210,4,60);
        if(debug)System.out.println("Wall bounds "+Arrays.toString(silhouette));
        // Distant scenery can also include gray pixels. Require bilateral support.
        for(int dx=W/2-8;dx>50;dx--){
            boolean found=false;
            for(int y=silhouette[2]+32;y<silhouette[3];y++){
                if(end.pct(213-dx,y,3,STONE)>66&&end.pct(213+dx,y,3,STONE)>66){found=true;break;}
            }
            if(found){silhouette[0]=213-dx-2;silhouette[1]=213+dx+2;break;}
        }
        int span=silhouette[1]-silhouette[0];
        if(span<200||Math.abs(silhouette[0]+silhouette[1]-W)>25)return;
        double pitch=span/(double)width;
        double top=silhouette[2];
        int yFront=0;
        for(int y=round(top)+20;y<silhouette[3];y++){
            if(end.pct(silhouette[0]+8,y,2,STONE)>55&&end.pct(silhouette[1]-8,y,2,STONE)>55){yFront=y+4;break;}
        }
        if(yFront-top<45)return;
        Camera best=null;double high=0;
        for(int p=42;p<=84;p+=2)for(int dy=-5;dy<=7;dy+=2){
            var c=new Camera(pitch,pitch*p/100.,top,yFront+dy,W/2.);
            double v=score(c,end);
            if(v>high){best=c;high=v;}
        }
        if(debug)System.out.println("Wall fit "+high+" "+best+" "+Arrays.toString(silhouette));
        if(high<74)return;
        for(var s:perimeter){
            int[] xy=best.project(s,width,depth);
            if(xy[0]<4||xy[1]<4||xy[0]>=W-4||xy[1]>=H-4)continue;
            // Only the exposed top course is visible from this angle. Do not fill lower layers.
            follow(seq,new Site(s.x,3,s.z),"stone_bricks","wall-rim",STONE,51,2,_->xy);
        }
    }
    static int[] bounds(Frame f,int bit,int x0,int y0,int x1,int y1,int minCol,int minRow){
        int left=x1,right=x0,top=y1,bottom=y0;
        int[] counts=new int[W];
        for(int y=y0;y<y1;y++){
            int count=0;
            for(int x=x0;x<x1;x++)if((f.mask[y*W+x]&bit)!=0){count++;counts[x]++;}
            if(count>=minRow){top=Math.min(y,top);bottom=y;}
        }
        for(int x=x0;x<x1;x++)if(counts[x]>=minCol){left=Math.min(left,x);right=x;}
        return new int[]{left,right,top,bottom};
    }
    void special(List<Frame> seq){
        Frame f=seq.get(seq.size()-4);
        for(var a:rooms)if(a.bridge()){
            int mid=a.x()+a.w()/2,back=a.z()+a.d()-1;
            if(f.area(VIOLET,90,26,336,210)>2700&&seq.getFirst().area(VIOLET,90,26,336,210)<900){
                int[] b=bounds(f,VIOLET,85,26,340,202,34,28);
                if(debug)System.out.println("Violet "+Arrays.toString(b));
                if(b[1]-b[0]>62&&b[3]-b[2]>62&&Math.abs((b[1]+b[0])/2-213)<42){
                    for(int i=0;i<4;i++)for(int k=0;k<5;k++){
                        if(i>0&&i<3&&k!=0&&k!=4)continue;
                        int u=round(b[0]+(i+.5)*(b[1]-b[0])/4);
                        int v=k==0?b[3]-6:round(b[2]+(4.5-k)*(b[3]-b[2])/4.2);
                        follow(seq,new Site(mid-2+i,a.h()+k,back),"obsidian","portal",VIOLET,25,k==0?3:5,_->new int[]{u,v});
                    }
                }
            }
            if(f.area(GOLD,90,60,335,163)>3400&&f.area(GOLD,90,60,335,163)-seq.getFirst().area(GOLD,90,60,335,163)>2700){
                int[] b=bounds(f,GOLD,65,51,362,164,16,65);
                if(debug)System.out.println("Gold "+Arrays.toString(b));
                int w=b[1]-b[0]+1,h=b[3]-b[2]+1;
                if(w>92&&h>43&&h<102&&Math.abs((b[0]+b[1])/2-213)<32){
                    // Ignore the top lid surface and measure repeated dark gaps between chest faces.
                    int cols=0,rows=0;
                    double best=0;
                    for(int nc=4;nc<=a.w()-2;nc++)for(int nr=2;nr<=a.h();nr++){
                        double pitch=w/(double)nc,rise=h/(nr+.72);
                        if(pitch<14||pitch>45||Math.abs(rise/pitch-.8)>.15)continue;
                        double val=0;
                        for(int u=0;u<nc;u++)for(int v=0;v<nr;v++){
                            int x=round(b[0]+(u+.5)*pitch),y=round(b[3]-(v+.5)*rise);
                            val+=f.pct(x,y,4,GOLD)-f.pct(round(x-pitch*.5),y,2,GOLD)*.42-f.pct(x,round(y+rise*.5),2,GOLD)*.36;
                        }
                        val/=nc*nr;
                        if(val>best){best=val;cols=nc;rows=nr;}
                    }
                    if(debug)System.out.println("Chest array "+cols+" x "+rows+" score "+best);
                    if(best>24)for(int i=0;i<cols;i++)for(int k=0;k<rows;k++){
                        int x=round(b[0]+(i+.5)*w/cols),y=round(b[3]-(k+.5)*h/(rows+.72));
                        follow(seq,new Site(a.x()+(a.w()-cols)/2+i,k,back-1),"chest[facing=north]","storage",GOLD,28,5,_->new int[]{x,y});
                    }
                }
            }
            if(a.h()>=2&&a.h()<=6&&a.w()>=8){
                int lanes=(a.w()-6)/2;
                // Find the two warm stair profiles either side of a neutral pair of railings.
                int top=H,low=0;
                for(int y=34;y<216;y++){
                    int pairs=0;
                    for(int d=50;d<=108;d++)if((f.mask[y*W+213-d]&WOOD)!=0&&(f.mask[y*W+213+d]&WOOD)!=0)pairs++;
                    if(pairs>=25){top=Math.min(top,y);low=y;}
                }
                if(low-top>80&&f.pct(213,low-8,6,GRASS)>45&&f.pct(170,(low+top)/2,5,STONE)>55){
                    if(debug)System.out.println("Paired treads "+top+" "+low);
                    for(int k=0;k<=a.h();k++){
                        double t=(k+.5)/(a.h()+1.);
                        int y=round(low-(low-top)*t*1.33/(1+.33*t));
                        for(int sign:new int[]{-1,1}){
                            int rail=mid+(sign<0?-2:1),z=a.z()-a.h()-1+k;
                            int inner=0,outer=0;
                            for(int d=38;d<130;d++)if(f.pct(213+d*sign,y,4,WOOD)>57){
                                if(inner==0)inner=d;outer=d;
                            }
                            if(outer-inner<22||outer-inner>76)continue;
                            int railX=213+sign*round(inner-(outer-inner)*.26);
                            int railY=y-round((low-top)*.13);
                            follow(seq,new Site(rail,k+1,z),prop("rim","stone_brick")+"_stairs[facing=south,half=bottom]","railing",STONE,55,4,_->new int[]{railX,railY});
                            for(int i=1;i<=lanes;i++){
                                int x=213+sign*round(inner+(outer-inner)*(i-.5)/lanes);
                                follow(seq,new Site(rail+sign*i,k,z),prop("stairWood","spruce")+"_stairs[facing=south,half=bottom]","stairs",WOOD,58,5,_->new int[]{x,y});
                            }
                        }
                    }
                }
            }
        }
        // A ridge is a long horizontal neutral stripe bracketed by matching runs of timber.
        if(f.area(GRASS,0,18,W,220)<17500)return;
        int y0=H,y1=0;
        for(int y=60;y<174;y++){
            int hits=0;
            for(int x=54;x<372;x++)if((f.mask[y*W+x]&STONE)!=0)hits++;
            if(hits>=264){y0=Math.min(y,y0);y1=y;}
        }
        if(y1-y0<13||y1-y0>39)return;
        int center=(y1+y0)/2;
        if(f.area(AMBER,105,center-48,320,center-16)<4450||f.area(AMBER,105,center+16,320,center+46)<4100)return;
        int[] b=bounds(f,STONE,0,y0,W,y1+1,(y1-y0)/2,150);
        if(debug)System.out.println("Ridge "+Arrays.toString(b));
        if(b[1]-b[0]<260||b[1]-b[0]>392)return;
        var wing=rooms.stream().filter(a->!a.bridge()&&a.roof().equals("gable")).min(Comparator.comparingInt(Finish.Room::x)).orElse(null);
        if(wing==null)return;
        int mid=wing.x()+wing.w()/2,peak=wing.h()+wing.w()/2;
        for(int j=-1;j<=wing.d();j++){
            int u=round(b[0]+(j+1.5)*(b[1]-b[0])/(wing.d()+2));
            follow(seq,new Site(mid,peak,wing.z()+j),prop("rim","stone_brick")+"_slab","ridge",STONE,50,4,_->new int[]{u,center});
        }
        for(int sign:new int[]{-1,1})for(int dist=1;dist<=wing.w()/2;dist++){
            int v=center+sign*round((y1-y0)*(.52+dist*.62));
            int l=W,r=0;
            for(int x=40;x<386;x++)if(f.pct(x,v,3,AMBER)>58){l=Math.min(l,x);r=Math.max(r,x);}
            if(r-l<170||r-l>302||Math.abs((r+l)/2-213)>16)continue;
            for(int i=0;i<wing.d();i++){
                int u=round(l+(i+.5)*(r-l)/wing.d());
                follow(seq,new Site(mid+sign*dist,peak-dist,wing.z()+i),prop("slope","spruce")+"_stairs[facing="+(sign<0?"east":"west")+",half=bottom]","roof",WOOD,56,3,_->new int[]{u,v});
            }
        }
    }
}
