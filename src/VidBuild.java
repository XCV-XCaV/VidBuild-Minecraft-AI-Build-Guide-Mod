package vidbuild;

import com.google.gson.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.*;
import vidbuild.GhostRenderer.Ghost;
import net.minecraft.network.chat.Component;
import org.lwjgl.sdl.SDLDialog;
import org.lwjgl.sdl.SDL_DialogFileCallback;
import org.lwjgl.system.MemoryUtil;
import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.*;
import static com.mojang.brigadier.arguments.IntegerArgumentType.*;

public final class VidBuild implements ClientModInitializer {

    private volatile int alpha=125;
    private volatile boolean lines;
    private static final GizmoStyle WALL=GizmoStyle.stroke(0xAD44EFFF,1.6f);
    private static final GizmoStyle ROOF=GizmoStyle.stroke(0xC5FFBB44,1.6f);
    private volatile List<Ghost> visible=List.of();
    private List<Ghost> blocks=List.of();
    private Blueprint plan;
    private String current;
    private boolean tracking,doubtful;
    private Map<Blueprint.Point,Blueprint.Evidence> evidence=Map.of();
    private int endFrame,cutoff,events;
    private Object world;
    private BlockPos origin;
    private int dx,dz,layer,refresh,remaining,mismatch;
    private final Map<String,net.minecraft.world.level.block.state.BlockState> wanted=new HashMap<>();
    private boolean hidden,busy;
    private boolean firstLaunch,openSetup;
    private volatile boolean settingUp;
    private volatile String setupStatus="";
    private Path setupChoice;
    private Path save;
    private SDL_DialogFileCallback picker;
    private Object importWorld;
    private final Map<BlockPos,Blueprint.Evidence> proof=new HashMap<>();

    @Override public void onInitializeClient() {
        save=FabricLoader.getInstance().getConfigDir().resolve("vidbuild/last.json");
        setupChoice=save.resolveSibling("ai-choice-v1.txt");
        firstLaunch=!Files.isRegularFile(setupChoice);
        ClientCommandRegistrationCallback.EVENT.register((d,_)->d.register(literal("vidbuild")
            .executes(_->help())
            .then(literal("demo").executes(_->start(Blueprint.DEMO)))
            .then(literal("setup").executes(_->{
                if(busy)return say("Finish the current import first.");
                openSetup=true;return 1;
            }))
            .then(literal("import").executes(_->pick(false))
                .then(literal("complex").executes(_->pick(true))))
            .then(literal("inbox").executes(_->inbox()))
            .then(literal("load").executes(_->load()))
            .then(literal("tracked").executes(_->timeline(true,endFrame)))
            .then(literal("estimate").executes(_->timeline(false,endFrame)))
            .then(literal("uncertain").executes(_->uncertain()))
            .then(literal("at").then(argument("seconds",com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0,1800))
                .executes(c->timeline(true,(int)Math.floor(30*com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"seconds"))))))
            .then(literal("here").executes(_->action("here",0,0,0)))
            .then(literal("rotate").executes(_->action("rotate",0,0,0)))
            .then(literal("hide").executes(_->action("hide",0,0,0)))
            .then(literal("show").executes(_->action("show",0,0,0)))
            .then(literal("all").executes(_->action("layer",0,0,0)))
            .then(literal("next").executes(_->action("layer",layer+1,0,0)))
            .then(literal("prev").executes(_->action("layer",Math.max(1,layer-1),0,0)))
            .then(literal("opacity").then(argument("percent",integer(10,90)).executes(c->{
                alpha=Math.round(2.55f*getInteger(c,"percent"));lines=false;return say("Ghost opacity "+getInteger(c,"percent")+"%.");
            })))
            .then(literal("wire").executes(_->{lines=true;return say("Wireframe enabled.");}))
            .then(literal("blocks").executes(_->{lines=false;return say("Ghost blocks enabled.");}))
            .then(literal("inspect").executes(_->inspect()))
            .then(literal("review").executes(_->review()))
            .then(literal("materials").executes(_->materials()))
            .then(literal("status").executes(_->status()))
            .then(literal("layer").then(argument("number",integer(1,96))
                .executes(c->action("layer",getInteger(c,"number"),0,0))))
            .then(literal("move").then(argument("x",integer(-128,128)).then(argument("y",integer(-128,128))
                .then(argument("z",integer(-128,128)).executes(c->action("move",getInteger(c,"x"),getInteger(c,"y"),getInteger(c,"z")))))))
            .then(literal("size").then(argument("width",integer(1,48)).then(argument("depth",integer(1,48))
                .then(argument("walls",integer(1,48)).then(argument("roof",integer(0,24))
                .executes(c->size(getInteger(c,"width"),getInteger(c,"depth"),getInteger(c,"walls"),getInteger(c,"roof")))))))
        )));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        LevelRenderEvents.COLLECT_SUBMITS.register(context->{
            if(!lines)try{GhostRenderer.submit(context,visible,alpha);}
            catch(RuntimeException ex){
                lines=true;
                System.err.println("VidBuild model error: "+ex);
                ex.printStackTrace();
                Minecraft.getInstance().execute(()->say("Model unavailable. Using wireframe."));
            }
        });
        LevelRenderEvents.BEFORE_GIZMOS.register(context->{
            if(!lines)return;
            var snapshot=visible;
            if(snapshot.isEmpty())return;
            try(var _=context.levelRenderer().collectPerFrameRenderThreadGizmos()){
                for(var g:snapshot) draw(g.pos(),g.roof());
            }
        });
    }

    static void draw(BlockPos pos,boolean roof) {
        Gizmos.cuboid(pos,0.002f,roof?ROOF:WALL);
    }
    private int say(String message) {
        var player=Minecraft.getInstance().player;
        if(player!=null)player.sendSystemMessage(Component.literal("§b[VidBuild] §f"+message));
        return 1;
    }
    private int help(){
        say("Use /vidbuild setup to check or install local AI tools.");
        say("View recorded changes with tracked or at SECONDS. Use estimate for inferred blocks.");
        say("Use /vidbuild demo, import, inbox, inspect, materials or load.");
        say("Adjust with here, rotate, move X Y Z or size WIDTH DEPTH WALLS ROOF.");
        return say("Use layer N, next, prev, all, hide, show, status, blocks, wire or opacity 10–90.");
    }
    private int inbox(){
        if(settingUp)return say(setupStatus+". Use /vidbuild setup to see progress.");
        if(busy)return say("An import is already running.");
        Path file=save.resolveSibling("input.mp4");
        if(!Files.isRegularFile(file))return say("Copy a clip to config/vidbuild/input.mp4 first.");
        importWorld=Minecraft.getInstance().level;
        busy=true;
        selected(file.toString(),false);
        return 1;
    }
    private int pick(boolean complex) {
        if(settingUp)return say(setupStatus+". Use /vidbuild setup to see progress.");
        if(busy)return say("Already importing. You can keep playing.");
        var mc=Minecraft.getInstance();
        importWorld=mc.level;
        busy=true;
        say("Choose a local build video. Frames are analyzed by Ollama on this computer.");
        try {
            if(picker==null)picker=SDL_DialogFileCallback.create((flag,files,_)->{
                long first=files==0?0:MemoryUtil.memGetAddress(files);
                String path=first==0?null:MemoryUtil.memUTF8(first);
                mc.execute(()->selected(path,flag==1));
            });
            SDLDialog.SDL_ShowOpenFileDialog(picker,complex?1L:0L,mc.getWindow().handle(),null,(String)null,false);
        }catch(RuntimeException|LinkageError e){
            busy=false;
            importWorld=null;
            return say("Could not open the system file picker.");
        }
        return 1;
    }
    private void selected(String path,boolean complex){
        var mc=Minecraft.getInstance();
        var initialWorld=importWorld;
        importWorld=null;
        if(path==null){busy=false;say("Import canceled.");return;}
        Thread.ofPlatform().daemon().name("VidBuild video import").start(()->{
            try {
                int port=LocalAI.prepare(false,_-> {});
                var json=Vision.analyze(Path.of(path),port,complex,s->mc.execute(()->say(s)));
                Blueprint.parse(json);
                String warning=save(json);
                mc.execute(()->{
                    if(mc.level==initialWorld && mc.player!=null)start(json);
                    else if(warning.isEmpty())say("Import finished. Use /vidbuild load.");
                    if(!warning.isEmpty())say(warning);
                });
            } catch(Exception | LinkageError e) {
                String message=e instanceof IOException || e instanceof IllegalArgumentException
                    ?e.getMessage():"Import failed ("+e.getClass().getSimpleName()+"). Try a short MP4.";
                mc.execute(()->say(message));
            } finally {mc.execute(()->busy=false);}
        });
    }
    private String save(String json){
        try {
            Files.createDirectories(save.getParent());
            var tmp=Files.createTempFile(save.getParent(),"vidbuild-",".tmp");
            try {
                Files.writeString(tmp,new GsonBuilder().setPrettyPrinting().create().toJson(JsonParser.parseString(json)));
                Files.move(tmp,save,StandardCopyOption.REPLACE_EXISTING);
            } finally {Files.deleteIfExists(tmp);}
            return "";
        } catch(IOException ex){return "Could not save config/vidbuild/last.json.";}
    }
    private int load(){
        try {
            if(!Files.exists(save))return say("No previous import. Try /vidbuild import.");
            if(Files.size(save)>4000000)return say("Last blueprint is too large.");
            return start(Files.readString(save));
        } catch(IOException e){return say("Could not read config/vidbuild/last.json.");}
    }
    private int start(String json) {
        try {
            var root=JsonParser.parseString(json).getAsJsonObject();
            var trace=root.getAsJsonObject("tracking");
            int count=trace==null?0:trace.getAsJsonArray("events").size();
            int end=trace==null?0:Blueprint.number(trace,"frames",1,54001)-1;
            plan=Blueprint.view(json,count>0,end);
            events=count;tracking=events>0;doubtful=false;cutoff=endFrame=end;
            evidence=Blueprint.evidence(json,end);proof.clear();
        }catch(RuntimeException ex){return say("Cannot load • "+ex.getMessage());}
        current=json;
        hidden=false;
        layer=plan.cells().size()>1800?1:0;
        here();
        rebuild();
        say("Guide starts 5 blocks ahead. Face the build site and use /vidbuild here to recenter.");
        if(tracking)say(events+" tracked changes. Use /vidbuild at 48 for a timestamp or /vidbuild estimate for inferred blocks.");
        else if(!json.equals(Blueprint.DEMO))say("Estimated guide. No tracked placements available.");
        say("Use /vidbuild inspect for evidence, /vidbuild review for frame checks or /vidbuild materials for counts.");
        return status();
    }
    private int timeline(boolean only,int frame){
        if(plan==null||events==0)return say("No tracked placements in this guide. Import a tutorial with a clear overhead grid.");
        cutoff=Math.min(frame,endFrame);tracking=only;doubtful=false;evidence=Blueprint.evidence(current,cutoff);
        plan=Blueprint.view(current,only,cutoff);
        hidden=false;layer=plan.cells().size()>1800?1:0;
        rebuild();
        return status();
    }
    private int uncertain(){
        if(plan==null||events==0)return say("No tracked placements in this guide.");
        var weak=Blueprint.uncertain(current);
        if(weak.cells().isEmpty())return say("No uncertain blocks were recorded in this guide.");
        plan=weak;tracking=false;doubtful=true;hidden=false;layer=0;
        rebuild();
        say(weak.cells().size()+" uncertain positions. Check these against the video. Use /vidbuild tracked to return.");
        return status();
    }
    private int size(int width,int depth,int walls,int roof) {
        if(plan==null)return say("Load a guide first.");
        if(events>0)return say("Tracked coordinates are fixed. Use move or rotate to align the guide.");
        var json=JsonParser.parseString(current).getAsJsonObject();
        var first=json.getAsJsonArray("parts").get(0).getAsJsonObject();
        first.addProperty("width",width);
        first.addProperty("depth",depth);
        first.addProperty("height",walls);
        first.addProperty("rise",roof);
        if(roof==0)first.addProperty("roof","open");
        else if(roof==1)first.addProperty("roof","flat");
        else if(Set.of("open","flat").contains(first.get("roof").getAsString()))first.addProperty("roof","gable");
        try {plan=Blueprint.parse(json.toString());}catch(RuntimeException e){return say(e.getMessage());}
        current=json.toString();
        layer=plan.cells().size()>1800?1:0;
        hidden=false;
        rebuild();
        return status();
    }
    private void here(){
        var mc=Minecraft.getInstance();
        world=mc.level;
        var facing=mc.player.getDirection();
        dx=facing.getStepX(); dz=facing.getStepZ();
        origin=mc.player.blockPosition().offset(dx*5,0,dz*5);
    }
    private int action(String op,int a,int b,int c) {
        if(plan==null)return say("Use /vidbuild demo, import or load first.");
        switch(op){
            case "here" -> here();
            case "rotate" -> {int old=dx;dx=-dz;dz=old;}
            case "move" -> origin=origin.offset(a,b,c);
            case "hide" -> {hidden=true;visible=List.of();return say("Guide hidden. Use /vidbuild show to restore.");}
            case "layer" -> {
                if(a>plan.height())return say("Last layer is "+plan.height()+".");
                if(a==0&&plan.cells().size()>1800)return say("Large guide. Use /vidbuild layer N for performance.");
                layer=a;
            }
        }
        hidden=false;
        rebuild();
        return status();
    }
    private void rebuild(){
        var list=new ArrayList<Ghost>();proof.clear();
        for(var cell:plan.cells())if(layer==0||cell.y()+1==layer) {
            var pos=origin.offset(-dz*cell.x()+dx*cell.z(),cell.y(),dx*cell.x()+dz*cell.z());
            list.add(new Ghost(pos,cell.roof(),cell.material(),dz==1?0:dx==-1?1:dz==-1?2:3));
            var known=evidence.get(new Blueprint.Point(cell.x(),cell.y(),cell.z()));
            if(known!=null)proof.put(pos,known);
        }
        wanted.clear();
        for(var ghost:list)wanted.computeIfAbsent(ghost.material(),id->GhostRenderer.state(id,ghost.rotation()));
        blocks=List.copyOf(list);
        refresh=0;
        tick(Minecraft.getInstance());
    }
    private int review(){
        if(plan==null||events==0)return say("Load a tracked guide first.");
        try{
            var t=JsonParser.parseString(current).getAsJsonObject().getAsJsonObject("tracking");
            if(!t.has("review"))return say("No full-frame review saved. Import the original video again for frame history.");
            var r=t.getAsJsonObject("review");
            say(String.format(Locale.ROOT,"%,d source frames • %,d earlier frame comparisons",
                r.get("sourceFrames").getAsInt(),r.get("priorComparisons").getAsLong()));
            say(r.get("reviewed").getAsInt()+" positions checked • "+r.get("timed").getAsInt()+" transitions • "+r.get("retimed").getAsInt()+" times refined");
            return say(r.get("recovered").getAsInt()+" recovered • "+r.get("demoted").getAsInt()+" moved to uncertain • "+r.get("laterViews").getAsInt()+" supported by later views");
        }catch(RuntimeException ex){return say("Invalid review data.");}
    }
    private int inspect(){
        if(plan==null||hidden)return say("Show a guide before inspecting it.");
        var player=Minecraft.getInstance().player;
        var start=player.getEyePosition();var dir=player.getLookAngle();
        var byPosition=new HashMap<BlockPos,Ghost>();
        for(var g:blocks)byPosition.put(g.pos(),g);
        for(int i=0;i<=960;i++){
            var pos=BlockPos.containing(start.add(dir.scale(i/16.0)));
            var target=byPosition.get(pos);
            if(target==null)continue;
            var state=wanted.get(target.material());
            var known=proof.get(pos);
            say(pos.toShortString()+" • "+net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(state));
            if(known==null)return say("Inferred. No direct evidence in the video.");
            if(known.checked()>0){
                String reason=switch(known.review()){
                    case "transition"->"Visible change";
                    case "recovered"->"Recovered change";
                    case "limited"->"Limited visibility";
                    default->"Timing uncertain";
                };
                say(reason+" • "+known.matching()+"/"+known.checked()+" colour matches"+(known.source()>=0?" • source frame "+known.source():""));
            }
            return say(String.format(Locale.ROOT,"%s • confidence %d%% • timeline %.3f s",known.status().substring(0,1).toUpperCase(Locale.ROOT)+known.status().substring(1),known.confidence(),known.frame()/30.));
        }
        return say("Aim at a guide position within 60 blocks.");
    }
    private int materials(){
        if(plan==null)return say("Load a guide first.");
        var counts=new TreeMap<String,Integer>();
        for(var g:blocks){
            String id=g.material().split("\\[",2)[0];
            if(g.material().contains("half=upper")||g.material().contains("part=head")||id.equals("nether_portal"))continue;
            if(id.equals("sweet_berry_bush"))id="sweet_berries";
            if(id.equals("potted_red_tulip")){counts.merge("flower_pot",1,Integer::sum);id="red_tulip";}
            counts.merge(id,1,Integer::sum);
        }
        say("Items for selected layers, including placed blocks. Light portal frames separately.");
        var items=new ArrayList<String>();counts.forEach((k,v)->items.add(v+" × "+k));
        for(int i=0;i<items.size();i+=4)say(String.join(" • ",items.subList(i,Math.min(i+4,items.size()))));
        return 1;
    }
    private int status(){
        if(settingUp)say(setupStatus);
        if(plan==null)return say(busy?"Analyzing video…":"No guide. Try /vidbuild demo.");
        if(events>0)say(tracking?String.format(Locale.ROOT,"Tracked through %.2f s • %d blocks from %d changes",cutoff/30.,plan.cells().size(),events):doubtful?"Uncertain positions only.":"Estimate includes inferred placements.");
        return say(plan.width()+" wide × "+plan.depth()+" deep × "+plan.height()+" high • "+
            (hidden?"hidden":layer==0?"all layers":"layer "+layer)+" • "+remaining+"/"+blocks.size()+" empty. "+mismatch+" mismatched.");
    }
    private static boolean orientationMatches(net.minecraft.world.level.block.state.BlockState a,net.minecraft.world.level.block.state.BlockState b){
        if(a==b)return true;
        for(var key:b.getProperties())switch(key.getName()){
            case "half","facing","part","axis","hinge","hanging","open","type" -> {
                if(!a.getValue(key).equals(b.getValue(key)))return false;
            }
        }
        return true;
    }
    private void chooseSetup(boolean allow){
        if(settingUp)return;
        settingUp=allow;
        setupStatus=allow?"Checking local tools":"Skipped";
        Thread.ofPlatform().daemon().name("VidBuild AI setup").start(()->{
            try{
                if(allow)LocalAI.prepare(true,s->setupStatus=s);
                Files.createDirectories(setupChoice.getParent());
                Files.writeString(setupChoice,allow?"ready":"skipped");
            }catch(Exception e){
                String msg=e instanceof IOException?e.getMessage():"Check the local tools and internet connection.";
                if(msg==null||msg.length()>116||msg.contains("://"))msg="Check disk space and the internet connection.";
                setupStatus="Setup failed. "+msg;
            }finally{
                settingUp=false;
                if(allow)Minecraft.getInstance().execute(()->say(setupStatus));
            }
        });
    }
    private void tick(Minecraft mc) {
        if(mc.gui.overlay()==null&&(firstLaunch&&mc.gui.screen() instanceof TitleScreen||openSetup&&mc.gui.screen()==null)){
            firstLaunch=false;openSetup=false;
            mc.gui.setScreen(new SetupScreen(mc.gui.screen(),this::chooseSetup,()->setupStatus,()->settingUp));
        }
        if(plan==null)return;
        if(world!=mc.level||mc.player==null){
            world=null; plan=null; blocks=List.of(); visible=List.of();  return;
        }
        if(hidden || --refresh>0)return;
        refresh=4;
        var list=new ArrayList<Ghost>();
        remaining=0;mismatch=0;
        for(var g:blocks){
            var actual=mc.level.getBlockState(g.pos());
            if(actual.isAir()){
                remaining++;
                if(mc.player.blockPosition().distSqr(g.pos())<=96*96)list.add(g);
            }else{
                var target=wanted.get(g.material());
                if(actual.getBlock()!=target.getBlock() || !orientationMatches(actual,target))mismatch++;
            }
        }
        if(!visible.equals(list)){
            visible=List.copyOf(list);
            
        }
    }
}
