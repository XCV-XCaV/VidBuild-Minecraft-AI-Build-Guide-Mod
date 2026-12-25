package vidbuild;

import com.google.gson.*;
import java.util.*;

record Blueprint(List<Cell> cells, int width, int height, int depth) {
    record Cell(int x,int y,int z,boolean roof,String material) {}
    record Block(boolean roof,String material) {}
    record Point(int x,int y,int z) {}
    static final String DEMO="""
        {"parts":[
        {"width":9,"height":4,"depth":7,"x":0,"y":0,"z":0,"shape":"box","roof":"gable","rise":5,"door":true},
        {"width":1,"height":5,"depth":1,"x":6,"y":4,"z":5,"shape":"solid","roof":"open","rise":0,"door":false}]}
        """;

    static Blueprint parse(String json) {return view(json,false,Integer.MAX_VALUE);}
    record Evidence(String status,int confidence,int frame,int early,int checked,int matching,int source,String review){}
    /** Evidence for active and uncertain positions, in the coordinates used by the guide. */
    static Map<Point,Evidence> evidence(String json,int frame){
        var out=new HashMap<Point,Evidence>();
        var plan=JsonParser.parseString(json).getAsJsonObject();
        if(!plan.has("tracking"))return out;
        var data=plan.getAsJsonObject("tracking");int[] o=origin(json);
        for(String key:List.of("uncertain","events"))if(data.has(key))for(var item:data.getAsJsonArray(key)){
            var e=item.getAsJsonObject();if(e.get("frame").getAsInt()>frame)continue;
            var p=new Point(e.get("x").getAsInt()-o[0],e.get("y").getAsInt()-o[1],e.get("z").getAsInt()-o[2]);
            if(e.has("action")&&e.get("action").getAsString().equals("remove")){out.remove(p);continue;}
            boolean rich=e.has("status");
            String review=e.has("review")?e.get("review").getAsString():"";
            out.put(p,new Evidence(rich?e.get("status").getAsString():"observed",rich?e.get("confidence").getAsInt():50,
                e.get("frame").getAsInt(),rich?e.get("early").getAsInt():e.get("frame").getAsInt(),
                e.has("checked")?number(e,"checked",0,1000000):0,e.has("matching")?number(e,"matching",0,1000000):0,
                e.has("sourceFrame")?number(e,"sourceFrame",0,FrameHistory.LIMIT):-1,review));
        }
        return out;
    }
    /** Offset between stored tracking coordinates and guide coordinates. */
    static int[] origin(String json){
        var o=new int[3];view(json,false,Integer.MAX_VALUE,o);return o;
    }
    /** Weakly supported positions. They are never part of the tracked view. */
    static Blueprint uncertain(String json){
        var plan=JsonParser.parseString(json).getAsJsonObject();var base=parse(json);int[] o=origin(json);
        var cells=new ArrayList<Cell>();
        if(plan.has("tracking")&&plan.getAsJsonObject("tracking").has("uncertain"))for(var item:plan.getAsJsonObject("tracking").getAsJsonArray("uncertain")){
            var e=item.getAsJsonObject();
            cells.add(new Cell(number(e,"x",-48,95)-o[0],number(e,"y",-1,94)-o[1],number(e,"z",-48,95)-o[2],false,known(e.get("block").getAsString())));
        }
        cells.sort(Comparator.comparingInt(Cell::y));
        return new Blueprint(List.copyOf(cells),base.width,base.height,base.depth);
    }
    static String known(String id){
        if(Set.of("obsidian","stone_bricks","chest[facing=north]","lantern","rose_bush[half=lower]","rose_bush[half=upper]").contains(id))return id;
        for(String w:Details.WOOD)if(id.equals(w+"_log")||id.equals(w+"_log[axis=x]")||id.equals(w+"_log[axis=z]")||id.equals(Finish.trap(w,"north"))||id.equals(Finish.trap(w,"west"))||id.equals(Finish.trap(w,"east")))return id;
        for(String family:Tracker.families)
            if(id.equals(family+"_slab")||id.equals(family+"_planks")&&Details.WOOD.contains(family)
                ||id.equals(Finish.steps(family,"south",false))||id.equals(Finish.steps(family,"west",false))
                ||id.equals(Finish.steps(family,"east",false))||id.equals(Finish.steps(family,"east",true))||id.equals(Finish.steps(family,"west",true)))return id;
        throw new IllegalArgumentException("Unknown tracked block");
    }
    static Blueprint view(String json,boolean tracked,int frame) {return view(json,tracked,frame,null);}
    private static Blueprint view(String json,boolean tracked,int frame,int[] offset) {
        try {
            var plan=JsonParser.parseString(json).getAsJsonObject();
            var parts=plan.getAsJsonArray("parts");
            if (parts.size()==0) throw new IllegalArgumentException("No building found. Try a clear clip of the finished build.");
            if (parts.size()>8) throw new IllegalArgumentException("Too many pieces. Try a simpler build.");
            Map<Point,Block> points=new LinkedHashMap<>();
            for(var item:parts) addPart(points,item.getAsJsonObject());
            if(plan.has("details"))new Finish(points,plan).decorate(parts);
            var observed=new LinkedHashMap<Point,Block>();
            if(plan.has("tracking")){
                var data=plan.getAsJsonObject("tracking");
                var events=data.getAsJsonArray("events");
                if(events.size()>12000||data.get("fps").getAsInt()!=30)throw new IllegalArgumentException("Invalid timeline");
                int last=-1;
                for(var item:events){
                    var e=item.getAsJsonObject();
                    int time=number(e,"frame",0,54000);
                    if(time<last)throw new IllegalArgumentException("Unsorted events");
                    last=time;
                    int x=number(e,"x",-48,95),y=number(e,"y",-1,94),z=number(e,"z",-48,95);
                    String id=known(e.get("block").getAsString());
                    var site=new Point(x,y,z);
                    // Only accept supported evidence types and already validated family names.
                    String type=e.get("view").getAsString();
                    boolean roof=type.equals("ridge")||type.equals("roof");
                    boolean gone=e.has("action")&&e.get("action").getAsString().equals("remove");
                    if(gone){if(time<=frame)observed.remove(site);continue;}
                    if(time<=frame)put(observed,x,y,z,roof,id);
                    // Keep one fixed origin for the estimate and every point on the timeline.
                    if(!Set.of("wall-rim","voxel","deck").contains(type)||!points.containsKey(site))put(points,x,y,z,roof,id);
                }
            }
            var xs=points.keySet().stream().mapToInt(Point::x).summaryStatistics();
            var ys=points.keySet().stream().mapToInt(Point::y).summaryStatistics();
            var zs=points.keySet().stream().mapToInt(Point::z).summaryStatistics();
            int w=xs.getMax()-xs.getMin()+1, h=ys.getMax()-ys.getMin()+1, d=zs.getMax()-zs.getMin()+1;
            if (points.isEmpty() || w>96 || h>96 || d>96) throw new IllegalArgumentException("Outline outside the 96-block limit.");
            if(offset!=null){offset[0]=xs.getMin()+w/2;offset[1]=ys.getMin();offset[2]=zs.getMin();}
            var cells=new ArrayList<Cell>();
            (tracked?observed:points).forEach((p,roof)->cells.add(new Cell(p.x-xs.getMin()-w/2,p.y-ys.getMin(),p.z-zs.getMin(),roof.roof(),roof.material())));
            cells.sort(Comparator.comparingInt(Cell::y));
            return new Blueprint(List.copyOf(cells),w,h,d);
        } catch(IllegalArgumentException ex) {throw ex;}
          catch(RuntimeException ex) {throw new IllegalArgumentException("Invalid blueprint. Use a shorter, clearer clip.",ex);}
    }

    static int number(JsonObject p,String key,int min,int max) {
        int n=p.get(key).getAsBigDecimal().intValueExact();
        if (n<min || n>max) throw new IllegalArgumentException(key+" must be "+min+" to "+max+".");
        return n;
    }
    static void put(Map<Point,Block> map,int x,int y,int z,boolean roof,String material) {
        map.put(new Point(x,y,z),new Block(roof,material));
        if(map.size()>12000) throw new IllegalArgumentException("Over 12,000 blocks. Use a smaller structure.");
    }
    static boolean inside(int i,int j,int w,int d,boolean round) {
        if(i<0||j<0||i>=w||j>=d)return false;
        if(!round)return true;
        double u=(2.0*i+1-w)/w,v=(2.0*j+1-d)/d;
        return u*u+v*v<=1.000001;
    }
    static void addPart(Map<Point,Block> map,JsonObject p) {
        int x=number(p,"x",-48,48),y=number(p,"y",-48,48),z=number(p,"z",-48,48);
        int w=number(p,"width",1,48),h=number(p,"height",1,48),d=number(p,"depth",1,48);
        String shape=p.get("shape").getAsString(), roof=p.get("roof").getAsString();
        boolean round=shape.equals("round"),solid=shape.equals("solid");
        if(!round&&!solid&&!shape.equals("box")) throw new IllegalArgumentException("Unknown wall shape.");
        if(!Set.of("gable","cross","hip","cone","flat","open").contains(roof)) throw new IllegalArgumentException("Unknown roof.");
        boolean door=p.get("door").getAsBoolean() && w>=3;
        boolean measured=p.has("stories"),recess=p.has("recess")&&p.get("recess").getAsBoolean();
        String lower=Palette.read(p,"lower","stone_bricks",Palette.WALL);
        String upper=Palette.read(p,"upper","oak_planks",Palette.WALL);
        String tiles=Palette.read(p,"roofMaterial","spruce_planks",Palette.ROOF);
        boolean glass=p.has("windows")&&p.get("windows").getAsBoolean();
        int rise=number(p,"rise",0,24);
        if(rise<2 && !roof.equals("open") && !roof.equals("flat"))
            rise=Math.max(2,(roof.equals("cross")?d:w)/2+1);
        for(int i=0;i<w;i++) for(int j=0;j<d;j++) {
            if(!inside(i,j,w,d,round))continue;
            boolean front=!inside(i,j-1,w,d,round),back=!inside(i,j+1,w,d,round);
            boolean side=!inside(i-1,j,w,d,round)||!inside(i+1,j,w,d,round);
            if(solid||front||back||side) for(int k=0;k<h;k++) {
                if(door&&front&&(i==w/2||(measured&&i==(w-1)/2))&&k<(recess?3:2))continue;
                boolean timber=k>=4 && upper.endsWith("_planks");
                String material=k<4?lower:upper;
                if(timber&&side&&(front||back||j==d/2))material=upper.replace("_planks","_log");
                if(glass&&!recess&&(k%4==1||k%4==2)) {
                    if((front||back)&&!side&&w>=5&&(k>=4?Math.abs(i-w/2)<=1:i==2||i==w-3))material="glass";
                    if(side&&!front&&!back&&d>=7&&(j==2||j==3||j==d-3||j==d-4))material="glass";
                }
                put(map,x+i,y+k,z+j,false,material);
            }
            if(roof.equals("open"))continue;
            int top=roofHeight(roof,rise,i,j,w,d);
            int bottom=top;
            if((roof.equals("gable")&&(front||back)) || (roof.equals("cross")&&side))bottom=0;
            else for(int dir=0;dir<4;dir++) {
                int u=i+(dir==0?1:dir==1?-1:0),v=j+(dir==2?1:dir==3?-1:0);
                int next=inside(u,v,w,d,round)?roofHeight(roof,rise,u,v,w,d):-1;
                bottom=Math.min(bottom,next+1);
            }
            for(int k=bottom;k<=top;k++){
                boolean gableEnd=roof.equals("gable")&&(front||back)||roof.equals("cross")&&side;
                String material=k<top&&gableEnd?upper:measured&&gableEnd?"stone_bricks":recess?"oak_planks":tiles;
                put(map,x+i,y+h+k,z+j,true,material);
            }
        }
    }
    static int roofHeight(String style,int rise,int i,int j,int w,int d) {
        double u=Math.min(i,w-1-i)/(double)Math.max(1,(w-1)/2);
        double v=Math.min(j,d-1-j)/(double)Math.max(1,(d-1)/2);
        double f=switch(style) {
            case "gable" -> u;
            case "cross" -> v;
            case "hip" -> Math.min(u,v);
            case "cone" -> Math.max(0,1-Math.hypot(1-u,1-v));
            default -> 0;
        };
        return (int)Math.round(f*Math.max(0,rise-1));
    }
}
