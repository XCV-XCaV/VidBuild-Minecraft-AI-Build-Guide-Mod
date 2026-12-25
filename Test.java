package vidbuild;
import java.nio.file.*;
import net.minecraft.gizmos.*;
import net.minecraft.core.BlockPos;
import java.util.*;
public class Test {
    private static void validateAndExport(Path source,Path target)throws Exception{
        String data=Files.readString(source);
        var p=Blueprint.parse(data);
        var locations=new HashSet<Blueprint.Point>();
        var materialCounts=new TreeMap<String,Integer>();
        var rows=new ArrayList<String>();
        rows.add("Layer,Right from front center,Depth from front,Block,Local properties,Roof,Count as item");
        for(var cell:p.cells()){
            assert locations.add(new Blueprint.Point(cell.x(),cell.y(),cell.z())):"duplicate block";
            assert cell.y()>=0 && cell.y()<p.height();
            assert cell.z()>=0 && cell.z()<p.depth();
            String[] state=cell.material().split("\\[",2);
            String id=state[0], props=state.length==2?state[1].replace("]",""):"";
            assert id.matches("[a-z0-9_]+");
            boolean item=!(props.contains("part=head")||props.contains("half=upper")||id.equals("nether_portal"));
            if(item)materialCounts.merge(id,1,Integer::sum);
            rows.add(String.format(Locale.ROOT,"%d,%d,%d,minecraft:%s,\"%s\",%s,%d",cell.y()+1,cell.x(),cell.z(),id,props,cell.roof(),item?1:0));
        }
        Files.write(target,rows);
        System.out.println("Exported "+p.cells().size()+" positions. "+p.width()+" x "+p.depth()+" x "+p.height());
        System.out.println(materialCounts);
        var json=com.google.gson.JsonParser.parseString(data).getAsJsonObject();
        if(json.has("details")){
            assert p.cells().stream().anyMatch(c->c.material().contains("stairs[facing=east"));
            assert p.cells().stream().anyMatch(c->c.material().contains("stairs[facing=west"));
            assert p.cells().stream().anyMatch(c->c.material().contains("half=top"));
            assert p.cells().stream().filter(c->c.material().contains("nether_portal")).count()==6;
            assert p.cells().stream().filter(c->c.material().equals("obsidian")).count()==14;
            assert p.cells().stream().filter(c->c.material().contains("_door[")&&c.material().contains("half=lower")).count()==
                   p.cells().stream().filter(c->c.material().contains("_door[")&&c.material().contains("half=upper")).count();
            assert p.cells().stream().filter(c->c.material().contains("part=foot")).count()==
                   p.cells().stream().filter(c->c.material().contains("part=head")).count();
            assert p.cells().stream().filter(c->c.material().equals("lantern")).count()>=2;
            var options=json.getAsJsonObject("details");
            // Specific checks against the tutorial fixture, independent of the code generating it.
            var byPoint=new HashMap<Blueprint.Point,String>();
            for(var c:p.cells())byPoint.put(new Blueprint.Point(c.x(),c.y(),c.z()),c.material());
            if(options.has("evidence")&&options.getAsJsonObject("evidence").has("neutralTrim")){
                assert options.get("entrance").getAsString().equals("paired");
                assert options.get("rim").getAsString().equals("stone_brick");
                assert options.get("slope").getAsString().equals("spruce");
                for(int step=0;step<4;step++){
                    for(int x:new int[]{-4,-3,2,3})
                        assert byPoint.get(new Blueprint.Point(x,step,step)).equals("spruce_stairs[facing=south,half=bottom]");
                    for(int x:new int[]{-2,1})
                        assert byPoint.get(new Blueprint.Point(x,step+1,step)).equals("stone_brick_stairs[facing=south,half=bottom]");
                }
                for(int mid:new int[]{-8,7}){
                    for(int depth=1;depth<=13;depth++){
                        assert byPoint.get(new Blueprint.Point(mid,11,depth)).equals("stone_brick_slab");
                        for(int s:new int[]{-1,1}){
                            String face=s<0?"east":"west";
                            for(int dist=1;dist<=4;dist++){
                                String material=(depth==1||depth==13||dist==4)?"stone_brick":"spruce";
                                assert byPoint.get(new Blueprint.Point(mid+s*dist,11-dist,depth)).equals(material+"_stairs[facing="+face+",half=bottom]");
                            }
                        }
                    }
                }
                for(var block:List.of("spruce_trapdoor","glass_pane","red_bed","red_carpet","chest","lantern","enchanting_table","bookshelf","flower_pot","brewing_stand","anvil","grindstone"))
                    assert materialCounts.getOrDefault(block,0)>0:block;
                assert materialCounts.get("red_bed")==4;
                assert p.width()==24:"Furnishing outside measured rooms";
                assert p.cells().stream().filter(c->c.material().startsWith("chest")&&c.y()==4).allMatch(c->Math.abs(c.x())>=5&&Math.abs(c.x())<=10&&c.z()==3);
                System.out.println("Both staircases, rails, opposite roof slopes, stone borders, ridge and furnishings verified.");
            }
            options.addProperty("shutterTrapdoors",false);
            options.addProperty("portal",false);
            options.addProperty("beds",false);
            options.addProperty("storageChests",false);
            options.addProperty("lanterns",false);
            var without=Blueprint.parse(json.toString());
            assert without.cells().stream().noneMatch(c->c.material().matches(".*(trapdoor|nether_portal|obsidian|_bed|chest|lantern).*"));
            options.addProperty("rim","bad_block");
            try{Blueprint.parse(json.toString());throw new AssertionError("Accepted invalid rim");}
            catch(IllegalArgumentException expected){}
            json.remove("details");
            assert Blueprint.parse(json.toString()).cells().size()<p.cells().size();
            System.out.println("State, feature exclusion and previous-format checks passed.");
        }
    }
    static Map<Tracker.Site,String> active(com.google.gson.JsonArray events,int frame){
        var map=new HashMap<Tracker.Site,String>();
        for(var item:events){
            var e=item.getAsJsonObject();if(e.get("frame").getAsInt()>frame)continue;
            var site=new Tracker.Site(e.get("x").getAsInt(),e.get("y").getAsInt(),e.get("z").getAsInt());
            if(e.has("action")&&e.get("action").getAsString().equals("remove"))map.remove(site);else map.put(site,e.get("block").getAsString());
        }
        return map;
    }
    /** Paint a world with invented materials and lighting that share nothing with the Duo video. */
    static byte[] paint(Scene.World w,Scene.Pose p,long seed){
        var out=new byte[Scene.W*Scene.H*3];var r=new Random(seed);
        double[][] base={{0,0,0},{176,92,74},{208,196,150}};
        double[] light={.62,.62,.4,1,.82,.5};
        for(int v=0;v<Scene.H;v++)for(int u=0;u<Scene.W;u++){
            double[] d=p.ray(u+.5,v+.5);int c=w.cast(p.x(),p.y(),p.z(),d,null);double[] m;
            if(c==0)m=new double[]{150,190,235};
            else if(c==1){
                double t=-p.y()/d[1];int x=(int)Math.floor((p.x()+t*d[0])*2),z=(int)Math.floor((p.z()+t*d[2])*2);
                double k=(Math.floorMod(x*7349+z*9151,17)-8)*1.3;m=new double[]{104+k,148+k,62+k};
            }else{double[] b=base[c/8];double k=light[c%8];m=new double[]{b[0]*k,b[1]*k,b[2]*k};}
            for(int j=0;j<3;j++)out[3*(v*Scene.W+u)+j]=(byte)Math.clamp(Math.round(m[j]+r.nextGaussian()*5),0,255);
        }
        return out;
    }
    static void space(){
        int width=12,depth=9;var base=new Scene.World(width,depth);
        // L-shaped plan. Material 1 borders, material 2 floors.
        java.util.function.BiPredicate<Integer,Integer> plan=(x,z)->x>=0&&z>=0&&x<width&&z<depth&&(x<7||z>=4);
        var walls=new ArrayList<Grow.Cell>();
        for(int x=0;x<width;x++)for(int z=0;z<depth;z++)if(plan.test(x,z)){
            boolean edge=!plan.test(x-1,z)||!plan.test(x+1,z)||!plan.test(x,z-1)||!plan.test(x,z+1);
            base.set(x,-1,z,edge?1:2);if(edge)walls.add(new Grow.Cell(x,0,z));
        }
        walls.sort(Comparator.comparingInt((Grow.Cell c)->-c.z()).thenComparingInt(Grow.Cell::x));
        var truth=new Scene.Pose(4.5,9.5,-6.5,.12,.68,Solver.FOCAL);
        var fit=Solver.register(base,width,depth,paint(base,truth,1));
        double off=Math.hypot(Math.hypot(fit.pose().x()-truth.x(),fit.pose().y()-truth.y()),fit.pose().z()-truth.z());
        System.out.printf(Locale.ROOT,"Synthetic camera error %.3f blocks, rival ratio %.2f%n",off,fit.ratio());
        assert fit.distinct()&&off<.35;
        // Nine seconds. Two-high walls rise at the back, and one block is temporary.
        var frames=new ArrayList<byte[]>();var numbers=new int[90];var world=base.copy();
        var temporary=new Grow.Cell(9,0,1);int raised=0;
        for(int i=0;i<90;i++){
            if(i>=5&&i%4==0&&raised<10){var c=walls.get(raised++);world.set(c.x(),0,c.z(),1);world.set(c.x(),1,c.z(),1);}
            world.set(temporary.x(),0,temporary.z(),i>=15&&i<55?2:0);
            double k=i/90.;
            frames.add(paint(world,new Scene.Pose(4.5+.2*k,9.5+.2*k,-6.5-.4*k,.12,.68,Solver.FOCAL),100+i));numbers[i]=i*3;
        }
        var out=Solver.agree(frames,numbers,base,new int[]{1,2},fit.pose(),width,depth);
        int hit=0,wrong=0;
        for(int k=0;k<world.cell.length;k++)if(base.cell[k]==0&&out.world().cell[k]!=0){if(out.world().cell[k]==world.cell[k])hit++;else wrong++;}
        System.out.println("Synthetic walls "+hit+" of "+2*raised+" correct, "+wrong+" false, "+out.uncertain().size()+" uncertain");
        assert hit>=2*raised*.7&&wrong<=1;
        var events=out.changes().stream().filter(c->c.cell().equals(temporary)).toList();
        System.out.println("Temporary block events "+events);
        assert events.size()==2&&events.get(0).placed()&&!events.get(1).placed():"temporary block not removed";
        assert Math.abs(events.get(0).frame()-45)<=30&&Math.abs(events.get(1).frame()-165)<=45;
        // A square, uniform, symmetrical plan has equivalent cameras and must be refused.
        var square=new Scene.World(9,9);for(int x=0;x<9;x++)for(int z=0;z<9;z++)square.set(x,-1,z,x==0||z==0||x==8||z==8?1:2);
        var same=Solver.register(square,9,9,paint(square,new Scene.Pose(4.5,9,-6,0,.68,Solver.FOCAL),3));
        System.out.printf(Locale.ROOT,"Symmetrical plan rival ratio %.3f%n",same.ratio());
        assert !same.distinct():"accepted an ambiguous camera";
        System.out.println("Camera, voxel, removal and ambiguity checks passed.");
    }
    /** An upper floor on an invented L-shaped building, with an opening, laid over the same material. */
    static void deck(){
        int width=12,depth=9,level=2;var base=new Scene.World(width,depth);var inside=new ArrayList<Grow.Cell>();
        java.util.function.BiPredicate<Integer,Integer> plan=(x,z)->x>=0&&z>=0&&x<width&&z<depth&&(x<7||z>=4);
        for(int z=0;z<depth;z++)for(int x=0;x<width;x++)if(plan.test(x,z)){
            boolean edge=!plan.test(x-1,z)||!plan.test(x+1,z)||!plan.test(x,z-1)||!plan.test(x,z+1);
            for(int y=-1;y<=(edge?level:-1);y++)base.set(x,y,z,edge?1:2);
            if(!edge&&!(x==1&&z>=5&&z<=6))inside.add(new Grow.Cell(x,level,z));
        }
        for(boolean built:new boolean[]{true,false}){
            var frames=new ArrayList<byte[]>();var numbers=new int[60];var world=base.copy();var when=new HashMap<Grow.Cell,Integer>();
            for(int i=0;i<60;i++){
                numbers[i]=i*3;
                if(built&&i>=8&&when.size()<inside.size()){var c=inside.get(when.size());when.put(c,i*3);world.set(c.x(),c.y(),c.z(),2);}
                double k=i/60.;frames.add(paint(world,new Scene.Pose(5+.3*k,11-.5*k,-4.5,.05,.95,Solver.FOCAL),500+i));
            }
            var found=Level.find(frames,numbers,base,new int[]{1,2},new Scene.Pose(5.05,11.05,-4.55,.05,.95,Solver.FOCAL),width,depth);
            if(!built){assert found.isEmpty():"invented a floor";continue;}
            assert found.size()==1&&found.getFirst().y()==level&&found.getFirst().id()==2:found;
            var blocks=found.getFirst().blocks();long right=blocks.stream().filter(b->when.containsKey(b.cell())).count();
            double late=blocks.stream().filter(b->b.watched()&&when.containsKey(b.cell())).mapToInt(b->Math.abs(b.frame()-when.get(b.cell()))).average().orElse(99);
            System.out.printf(Locale.ROOT,"Synthetic floor %d of %d placed blocks, %d false, %d watched with mean timing error %.1f frames%n",right,when.size(),blocks.size()-right,blocks.stream().filter(Level.Block::watched).count(),late);
            assert right>=when.size()*.85&&right==blocks.size()&&late<=3;
            // The two floors share one colour here. A block whose arrival cannot be seen must say so.
            assert blocks.stream().filter(Level.Block::watched).count()>=when.size()*.6&&blocks.stream().filter(b->!b.watched()).allMatch(b->b.early()==0);
        }
        System.out.println("Floor height, opening, timing and empty checks passed.");
    }
    static void history(Path vfr)throws Exception{
        var nativeClip=new FrameHistory();
        nativeClip.read(vfr,(i,tick,_)->{
            double expected=i<30?i*.5:15+(i-30);
            assert Math.abs(tick-expected)<.0001:"bad VFR timestamp "+i+" "+tick;
        });
        assert nativeClip.frames.size()==60&&nativeClip.pairs==1770;
        byte[] blank=new byte[Tracker.W*Tracker.H*3],stone=blank.clone();
        Arrays.fill(stone,(byte)155);
        var states=new FrameHistory();
        for(int i=0;i<32;i++)states.add(i==0||i==31?stone:blank,i*33333L);
        assert states.frames.getLast().nearest()==0;
        int[] points=new int[61];Arrays.fill(points,Tracker.W*120+213);
        var path=new Trail(new Tracker.Site(0,-1,0),"stone_bricks","foundation",0,1,points,Tracker.STONE,.60,2,null,null);
        for(int mode=0;mode<5;mode++){
            var r=new Review(List.of(path));
            for(int i=0;i<=60;i++){
                boolean filled=switch(mode){
                    case 0->i>=19||i==3;
                    case 1->i==19;
                    case 2->true;
                    case 3->i<12||i>=19;
                    default->i>=19&&i!=23;
                };
                var rgb=filled?stone:blank;
                r.accept(r.archive.add(rgb,Math.round(i*1e6/30)),i,rgb);
            }
            int selected=r.transition(r.all.getFirst(),21);
            assert selected==(mode==0||mode==4?19:-1):"history test "+mode+" got "+selected;
        }
        System.out.println("All 60 VFR frames, 1770 pairs, distant revisit, timing, flash, persistent object, occlusion and dropout checks passed.");
    }
    static void setupChecks()throws Exception{
        var folder=Files.createTempDirectory("vidbuild-test");
        Path zip=folder.resolve("test.zip");
        try{
            try(var z=new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))){
                z.putNextEntry(new java.util.zip.ZipEntry("../outside/ffmpeg.exe"));
                z.write(new byte[]{0,1,2});z.closeEntry();
            }
            try{Tools.unpack(zip,folder,Tools.VIDEO);throw new AssertionError("accepted unsafe path");}
            catch(java.io.IOException expected){assert expected.getMessage().contains("Unsafe");}
            var bad=new Tools.Bundle("bad","",Files.size(zip),100,"0".repeat(64),"bad.exe");
            try{Tools.verify(zip,bad);throw new AssertionError("accepted wrong hash");}
            catch(java.io.IOException expected){assert expected.getMessage().contains("Integrity");}
        }finally{Files.deleteIfExists(zip);Files.deleteIfExists(folder);}
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var pulls=new java.util.concurrent.atomic.AtomicInteger();
        var state=new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/api/",ex->{
            String body=new String(ex.getRequestBody().readAllBytes());
            String text="{}";int code=200;
            if(!body.contains("gemma3:4b"))code=400;
            else if(ex.getRequestURI().getPath().endsWith("/show")){
                if(state.get()==0)code=404;
                else text=state.get()==1?"{\"capabilities\":[\"vision\"]}":"{\"capabilities\":[]}";
            }else{
                int attempt=pulls.incrementAndGet();
                if(attempt==1)text="{\"error\":\"interrupted\"}";
                else{
                    text="{\"total\":200000000,\"completed\":100000000}\n{\"status\":\"success\"}\n";
                    state.set(1);
                }
            }
            byte[] result=text.getBytes();
            ex.sendResponseHeaders(code,result.length);
            try(var out=ex.getResponseBody()){out.write(result);}
        });
        server.start();
        try{
            int port=server.getAddress().getPort();
            var notes=new ArrayList<String>();
            try{LocalAI.ensureModel(port,false,notes::add);throw new AssertionError("no model");}
            catch(java.io.IOException expected){assert pulls.get()==0;}
            try{LocalAI.ensureModel(port,true,notes::add);throw new AssertionError("ignored interrupted pull");}
            catch(java.io.IOException expected){assert pulls.get()==1;}
            LocalAI.ensureModel(port,true,notes::add);
            LocalAI.ensureModel(port,true,notes::add);
            assert pulls.get()==2&&notes.stream().anyMatch(s->s.endsWith("50%"));
            state.set(2);
            try{LocalAI.ensureModel(port,true,notes::add);throw new AssertionError("accepted text-only model");}
            catch(java.io.IOException expected){assert expected.getMessage().contains("vision");}
        }finally{server.stop(0);}
        System.out.println("Setup checks passed for bad hash, unsafe path, consent, failure, retry, progress, reuse and missing vision.");
    }
    public static void main(String[] args) throws Exception {
        if(args[0].equals("setup-test")){setupChecks();return;}
        if(args[0].equals("detect-test")){
            for(String s:List.of("ffmpeg","ffprobe","ollama")){
                var exe=Tools.locate(Path.of("empty-test-root"),s.equals("ollama")?Tools.AI:Tools.VIDEO,s);
                System.out.println("On PATH "+s+" detected "+(exe!=null));assert exe!=null;
            }
            return;
        }
        if(args[0].equals("model-test")){
            if(System.getenv("OLLAMA_MODELS")==null)throw new IllegalStateException("Use an isolated model store");
            int port=LocalAI.start(Path.of(args[1]).toAbsolutePath());
            assert !LocalAI.ready(port):"Expected a missing model";
            LocalAI.ensureModel(port,true,System.out::println);
            LocalAI.ensureModel(port,false,System.out::println);
            assert LocalAI.ready(port);
            System.out.println("Isolated Ollama started, model pulled, vision and reuse verified.");return;
        }
        if(args[0].equals("download-test")){
            var target=Path.of(args[1]).toAbsolutePath();
            var bundle=args[2].equals("video")?Tools.VIDEO:Tools.AI;
            var dir=Tools.install(target,bundle,System.out::println);
            assert Tools.install(target,bundle,x->{throw new AssertionError("Redownload "+x);}).equals(dir);
            if(bundle==Tools.VIDEO){
                Tools.video=dir.resolve("ffmpeg.exe"); Tools.probe=dir.resolve("ffprobe.exe");
                assert Vision.duration(Path.of("variable16.mp4"))>1;
                history(Path.of("variable16.mp4"));
            }
            System.out.println("Verified fresh installation and reuse of "+bundle.dir());return;
        }
        if(args[0].equals("regression")){
            setupChecks();
            history(Path.of("variable16.mp4"));
            main(new String[]{"test"});
            main(new String[]{"fallback","test house.mp4"});
            deck();space();
            return;
        }
        if(args[0].equals("history")){history(Path.of(args[1]));return;}
        if(args[0].equals("upper")){
            var gson=new com.google.gson.Gson();
            var root=com.google.gson.JsonParser.parseString(Files.readString(Path.of(args[1]))).getAsJsonObject();
            var t=new Tracker(root);
            for(var row:root.getAsJsonObject("tracking").getAsJsonArray("events")){
                var e=gson.fromJson(row,Tracker.Event.class);
                if(e.frame()<2587)t.record(new Tracker.Site(e.x(),e.y(),e.z()),e);
            }
            try(var file=Files.newInputStream(Path.of(args[2]))){
                var list=new ArrayList<Tracker.Frame>();
                for(int i=2589;i<4040;i+=3){
                    var frame=file.readNBytes(426*240*3);
                    if(frame.length==0)break;
                    list.add(Tracker.decode(i,frame));
                }
                for(var el:root.getAsJsonObject("tracking").getAsJsonArray("cameras")){
                    int a=el.getAsJsonObject().get("from").getAsInt(),b=el.getAsJsonObject().get("to").getAsInt();
                    if(a<2587)continue;
                    var clip=list.stream().filter(f->f.n()>=a&&f.n()<=b).toList();
                    System.out.println("Shot "+a);
                    Upper.analyze(t,clip,true);
                }
            }
            Files.writeString(Path.of(args[3]),gson.toJson(t.events.values()));
            return;
        }
        if(args[0].equals("deck")){deck();return;}
        if(args[0].equals("space")){space();return;}
        if(args[0].equals("verify")){
            String input=Files.readString(Path.of(args[1]));
            var root=com.google.gson.JsonParser.parseString(input).getAsJsonObject();
            var data=root.getAsJsonObject("tracking");
            var events=data.getAsJsonArray("events");
            assert data.get("frames").getAsInt()==4040;
            var result=Blueprint.view(input,true,Integer.MAX_VALUE);
            var estimate=Blueprint.parse(input);
            assert estimate.cells().size()>result.cells().size();
            assert result.cells().size()==active(events,Integer.MAX_VALUE).size();
            assert result.width()==24&&result.height()==13&&result.depth()==16;
            int last=-1;
            var unique=new HashSet<Tracker.Site>();
            var rows=new ArrayList<String>();
            rows.add("Time in seconds,Frame at 30 fps,Layer,Right from center,Depth from front,Proposed Minecraft state,View,Sample pixel X,Sample pixel Y,Detector support,Action,Evidence,Confidence,Earlier bound,Source frame (zero-based),Source time (microseconds),Frames checked,Matching patches,Review,Initial proposal frame");
            for(var item:events){
                var e=new com.google.gson.Gson().fromJson(item,Tracker.Event.class);
                assert e.frame()>=last&&e.frame()<4040&&e.support()>=5;
                var here=new Tracker.Site(e.x(),e.y(),e.z());
                // Several events may share a coordinate, but placements and removals must alternate.
                if(e.action().equals("remove"))assert unique.remove(here):"removed before placement "+here;
                else assert unique.add(here):"placed twice "+here;
                assert Set.of("observed","seen","confirmed").contains(e.status())&&e.confidence()>0&&e.confidence()<=98;
                assert e.early()<=e.frame();
                assert e.u()>=0&&e.u()<426&&e.v()>=0&&e.v()<240;
                if(active(events,Integer.MAX_VALUE).getOrDefault(here,"").equals(e.block()))assert result.cells().stream().anyMatch(c->c.x()==e.x()-11&&c.y()==e.y()+1&&c.z()==e.z()+2&&c.material().equals(e.block()));
                last=e.frame();
                var raw=item.getAsJsonObject();
                var row=new StringBuilder(String.format(Locale.ROOT,"%.3f,%d,%d,%d,%d,\"minecraft:%s\",%s,%d,%d,%d,%s,%s,%d,%d",e.frame()/30.,e.frame(),e.y()+2,e.x()-11,e.z()+2,e.block(),e.view(),e.u(),e.v(),e.support(),e.action(),e.status(),e.confidence(),e.early()));
                for(var key:List.of("sourceFrame","sourceUs","checked","matching","review","proposalFrame")){
                    row.append(',');
                    if(raw.has(key))row.append(raw.get(key).getAsString());
                }
                rows.add(row.toString());
                if(data.has("review")){
                    assert raw.get("checked").getAsInt()>=raw.get("matching").getAsInt();
                    if(raw.has("sourceFrame"))assert raw.get("sourceFrame").getAsInt()==e.frame();
                }
            }
            for(int tick:new int[]{0,170,300,500,684,1006,1440,2420,3500,4039}){
                var snap=Blueprint.view(input,true,tick);
                int count=active(events,tick).size();
                assert snap.cells().size()==count&&snap.width()==result.width()&&snap.depth()==result.depth();
                System.out.println(tick/30.+" seconds = "+count+" changes");
            }
            assert Blueprint.view(input,true,300).cells().stream().allMatch(c->c.y()==0&&c.material().equals("stone_bricks"));
            assert Blueprint.view(input,true,1440).cells().stream().filter(c->c.material().equals("spruce_stairs[facing=south,half=bottom]")).count()==16;
            // The same probe on a static scene and a briefly occluded scene must not emit a placement.
            var tracker=new Tracker(root);
            var seq=new ArrayList<Tracker.Frame>();
            byte[] off=new byte[Tracker.W*Tracker.H],on=off.clone();Arrays.fill(on,(byte)Tracker.STONE);
            var site=new Tracker.Site(0,0,0);
            for(int transition:new int[]{0,8,14,30}){
                tracker.events.clear();seq.clear();
                for(int n=0;n<30;n++)seq.add(new Tracker.Frame(n,n>=transition||n==2?on:off));
                tracker.follow(seq,site,"stone_bricks","test",Tracker.STONE,60,2,_->new int[]{20,20});
                if(transition==0||transition==30)assert tracker.events.isEmpty();
                else assert tracker.events.get(site).frame()==transition;
            }
            root.remove("tracking");
            assert Blueprint.view(root.toString(),true,Integer.MAX_VALUE).cells().isEmpty();
            assert !Blueprint.parse(root.toString()).cells().isEmpty();
            Files.write(Path.of(args[2]),rows);
            System.out.println("Passed event order, unique positions, alignment, time, static image, occlusion, shifted onset and legacy checks. Estimated "+estimate.cells().size());
        }
        if(args[0].equals("propose")){
            System.setProperty("vidbuild.trace","true");
            var t=new Tracker(com.google.gson.JsonParser.parseString(Files.readString(Path.of(args[2]))).getAsJsonObject());
            t.note=System.out::println;
            t.read(Path.of(args[1]),t.note);
            t.finish();
            t.root.add("trails",new com.google.gson.Gson().toJsonTree(t.trails));
            Files.writeString(Path.of(args[3]),t.root.toString());
        }
        if(args[0].equals("review")){
            var t=com.google.gson.JsonParser.parseString(Files.readString(Path.of(args[2]))).getAsJsonObject();
            var trails=Arrays.asList(new com.google.gson.Gson().fromJson(t.remove("trails"),Trail[].class));
            Files.writeString(Path.of(args[3]),Review.run(Path.of(args[1]),t,trails,System.out::println));
        }
        if(args[0].equals("track")){
            System.setProperty("vidbuild.trace","true");
            String json=Tracker.track(Path.of(args[1]),Files.readString(Path.of(args[2])),System.out::println);
            Files.writeString(Path.of(args[3]),json);
        }
        if(args[0].equals("resample")){
            // Reuse the two local model passes while retesting image measurements against the original file.
            Path file=Path.of(args[1]);
            double duration=Vision.duration(file);
            var root=com.google.gson.JsonParser.parseString(Files.readString(Path.of(args[2]))).getAsJsonObject();
            var signals=new Details.Signals();
            for(double[] set:List.of(Details.VIEWS,Details.SIDE_VIEWS))for(double fraction:set){
                int before=signals.roseFrames;
                signals.inspect(Survey.frame(file,duration*fraction,512),fraction);
                if(signals.roseFrames>before)System.out.println("Floral clusters at "+duration*fraction+" s");
            }
            signals.combine(root.getAsJsonObject("details"),root.getAsJsonArray("parts").get(0).getAsJsonObject());
            System.out.println(root.getAsJsonObject("details").get("evidence"));
            Files.writeString(Path.of(args[3]),new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(root));
            validateAndExport(Path.of(args[3]),Path.of(args[4]));
        }
        if(args[0].equals("export"))validateAndExport(Path.of(args[1]),Path.of(args[2]));
        if(args[0].equals("fallback")){
            var clip=Path.of(args[1]);
            assert Survey.find(clip,Vision.duration(clip))==null;
            for(String s:List.of("movie.txt","missing.mp4")){
                try {Vision.duration(Path.of(s));throw new AssertionError("Invalid input accepted");}
                catch(java.io.IOException expected){}
            }
            // Stand-in for the model only. FFmpeg, the detector and parser are real.
            var http=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
            int port=http.getAddress().getPort();
            var gson=new com.google.gson.Gson();
            http.createContext("/api/chat",ex->{
                var j=com.google.gson.JsonParser.parseString(new String(ex.getRequestBody().readAllBytes())).getAsJsonObject();
                boolean multi=j.getAsJsonObject("format").getAsJsonObject("properties").has("parts");
                String response=multi?Blueprint.DEMO:"{\"width\":8,\"height\":5,\"depth\":7,\"shape\":\"box\",\"roof\":\"flat\",\"rise\":1,\"door\":true}";
                byte[] out=gson.toJson(Map.of("message",Map.of("content",response))).getBytes();
                ex.sendResponseHeaders(200,out.length);
                try(var body=ex.getResponseBody()){body.write(out);}
            });
            http.start();
            try{
                assert Blueprint.parse(Vision.analyze(clip,port,false,_->{})).width()==8;
                assert Blueprint.parse(Vision.analyze(clip,port,true,_->{})).equals(Blueprint.parse(Blueprint.DEMO));
            }finally{http.stop(0);}
            System.out.println("Fallback, complex response and invalid file checks passed.");
        }
        if(args[0].equals("test")){
            var demo=Blueprint.parse(Blueprint.DEMO);
            assert demo.width()==9 && demo.height()==9 && demo.depth()==7;
            assert demo.cells().stream().noneMatch(b->b.x()==0&&b.y()<2&&b.z()==0);
            assert demo.cells().stream().anyMatch(b->b.roof()&&b.y()==8&&b.x()==0);
            var coords=new HashSet<Blueprint.Point>();
            var collector=new SimpleGizmoCollector();
            try(var _=Gizmos.withCollector(collector)) {
                for(var b:demo.cells()){
                    assert coords.add(new Blueprint.Point(b.x(),b.y(),b.z()));
                    VidBuild.draw(new BlockPos(b.x(),b.y(),b.z()),b.roof());
                }
            }
            assert collector.drainGizmos().size()==demo.cells().size();
            System.out.println("Minecraft 26.4.1 collected "+coords.size()+" distinct demo block outlines.");
            for(String s:List.of("flat","open","hip","cone","cross","gable")){
                var shape=Blueprint.parse(Blueprint.DEMO.replace("gable",s).replace("box","round"));
                assert !shape.cells().isEmpty();
            }
            for(String bad:List.of("{}","{}[]","{\"parts\":[]}",Blueprint.DEMO.replace("\"width\":9","\"width\":90"))){
                try{Blueprint.parse(bad);throw new AssertionError("Accepted invalid plan");}
                catch(IllegalArgumentException expected){}
            }
            var grid=Survey.fit(List.of(new Survey.Room(30,40,90,120),new Survey.Room(100,30,190,120)),.1);
            assert grid!=null && grid.wings().equals(List.of(new Survey.Wing(0,0,8,10),new Survey.Wing(7,0,11,11)));
            assert Survey.fit(List.of(),0)==null;
            if(args.length>1){
                var auto=Blueprint.parse(Files.readString(Path.of(args[1])));
                var ref=Blueprint.parse(Files.readString(Path.of(args[2])));
                var a=new HashSet<Blueprint.Point>();var b=new HashSet<Blueprint.Point>();
                auto.cells().forEach(c->a.add(new Blueprint.Point(c.x(),c.y(),c.z())));
                ref.cells().forEach(c->b.add(new Blueprint.Point(c.x(),c.y(),c.z())));
                var common=new HashSet<>(a);common.retainAll(b);
                System.out.println("Guide "+auto.width()+" x "+auto.depth()+" x "+auto.height()+", shared "+common.size()+" of "+b.size()+", predicted "+a.size());
                assert a.equals(b);
                System.out.println(auto.cells().stream().collect(java.util.stream.Collectors.groupingBy(Blueprint.Cell::material,java.util.stream.Collectors.counting())));
            }
            System.out.println("Door, ridge, shapes, grid and invalid input tests passed.");
        }
        if(args[0].equals("video")) {
            String plan=Vision.analyze(Path.of(args[1]),Integer.parseInt(args[2]),false,System.out::println);
            System.out.println(plan);
            System.out.println(Blueprint.parse(plan).cells().size()+" cells");
        }
    }
}
