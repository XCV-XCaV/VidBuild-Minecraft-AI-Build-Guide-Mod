package vidbuild;
import java.util.*;
import com.google.gson.*;
import static vidbuild.Blueprint.*;

/** Turn frame classifications into local block states. Geometry is inferred from
 * measured room bounds. Local front is north, and local +X goes to the right. */
final class Finish {
    final Map<Point,Block> grid;
    final JsonObject flags;
    final String deck,rim,slope,post,shutter,stair;
    final boolean measured;
    int outerLeft,outerRight;
    record Room(int x,int y,int z,int w,int h,int d,boolean bridge,boolean door,String roof){
        Room(JsonObject p){this(p.get("x").getAsInt(),p.get("y").getAsInt(),p.get("z").getAsInt(),
            p.get("width").getAsInt(),p.get("height").getAsInt(),p.get("depth").getAsInt(),
            p.has("recess")&&p.get("recess").getAsBoolean(),p.get("door").getAsBoolean(),p.get("roof").getAsString());}
    }
    Finish(Map<Point,Block> map,JsonObject plan){
        grid=map;flags=plan.getAsJsonObject("details");
        measured=plan.has("measured")&&plan.get("measured").getAsBoolean();
        deck=Palette.read(flags,"deck","spruce",Details.WOOD);
        rim=Palette.read(flags,"rim","stone_brick",Details.EDGE);
        var names=new ArrayList<>(Details.WOOD);names.addAll(Details.EDGE);
        slope=Palette.read(flags,"slope",deck,names);
        post=Palette.read(flags,"posts","oak",Details.WOOD);
        shutter=Palette.read(flags,"shutterWood","spruce",Details.WOOD);
        stair=Palette.read(flags,"stairWood",deck,Details.WOOD);
    }
    boolean has(String feature){return flags.has(feature)&&flags.get(feature).getAsBoolean();}
    void at(int x,int y,int z,String material){put(grid,x,y,z,false,material);}
    void free(int x,int y,int z,String material){if(!grid.containsKey(new Point(x,y,z)))at(x,y,z,material);}
    static String steps(String type,String direction,boolean upside){
        return type+"_stairs[facing="+direction+",half="+(upside?"top":"bottom")+"]";
    }
    static String pane(boolean across){return "glass_pane["+(across?"west=true,east=true":"north=true,south=true")+"]";}
    static String trap(String wood,String facing){return wood+"_trapdoor[open=true,facing="+facing+"]";}
    void decorate(JsonArray parts){
        List<Room> rooms=new ArrayList<>();
        for(var item:parts){
            var p=item.getAsJsonObject();
            if(!p.get("shape").getAsString().equals("box"))continue;
            Room a=new Room(p);
            if(a.w>=4&&a.d>=4)rooms.add(a);
        }
        outerLeft=rooms.stream().mapToInt(Room::x).min().orElse(0);
        outerRight=rooms.stream().mapToInt(a->a.x+a.w-1).max().orElse(0);
        for(Room a:rooms){
            if(a.bridge)continue;
            if(has("roofStairs")&&(a.roof.equals("gable")||a.roof.equals("cross")))gable(a);
            windows(a);
            if(measured&&a.h>=8)upper(a);
        }
        for(Room a:rooms)if(a.bridge){
            porch(a);
            for(Room b:rooms)if(!b.bridge&&(b.x+b.w-1==a.x||b.x==a.x+a.w-1)){
                boolean left=b.x<a.x;
                int boundary=left?a.x:a.x+a.w-1;
                int entry=b.z+b.d/2+1;
                if(entry+1>=Math.min(a.z+a.d-1,b.z+b.d-1))continue;
                for(int j=entry;j<=entry+1;j++){
                    for(int k=0;k<3;k++)grid.remove(new Point(boundary,b.y+k,j));
                    if(has("doubleDoors")&&b.h>=7)for(int k=0;k<2;k++)
                        at(boundary,b.y+4+k,j,"oak_door[facing="+(left?"west":"east")+",half="+(k==0?"lower":"upper")+",hinge="+((j==entry)==left?"left":"right")+"]");
                }
                // An interior divider has no outside shutters or external glass on its lower floor.
                for(int j=a.z;j<b.z+b.d;j++)for(int k=1;k<=2;k++){
                    var key=new Point(boundary+(left?1:-1),b.y+k,j);
                    var prior=grid.get(key);
                    if(prior!=null&&prior.material().contains("trapdoor"))grid.remove(key);
                    var panel=grid.get(new Point(boundary,b.y+k,j));
                    if(panel!=null&&panel.material().startsWith("glass"))at(boundary,b.y+k,j,"stone_bricks");
                }
            }
        }
        for(Room a:rooms){
            if(a.door)doors(a);
            if(measured&&a.w>=6&&a.d>=7)furnish(a,rooms);
        }
    }
    void gable(Room a){
        boolean rotated=a.roof.equals("cross");
        int span=rotated?a.d:a.w,len=rotated?a.w:a.d;
        int high=grid.entrySet().stream().filter(e->e.getValue().roof()&&e.getKey().x()>=a.x&&e.getKey().x()<a.x+a.w&&e.getKey().z()>=a.z&&e.getKey().z()<a.z+a.d).mapToInt(e->e.getKey().y()).max().orElse(a.y+a.h);
        int rise=high-a.y-a.h+1;
        if(rise<2||Math.abs(rise-(span+1)/2)>1)return;
        for(int i=-1;i<=span;i++)for(int j=-1;j<=len;j++){
            int x=a.x+(rotated?j:i),z=a.z+(rotated?i:j);
            int dist=Math.min(i,span-1-i);
            int y=a.y+a.h+(dist<0?-1:(int)Math.round(dist*(rise-1.0)/Math.max(1,(span-1)/2)));
            boolean edge=j==-1||j==len,crest=dist==(span-1)/2;
            String side=i<span/2?(rotated?"south":"east"):(rotated?"north":"west");
            String reverse=i<span/2?(rotated?"north":"west"):(rotated?"south":"east");
            String mat=crest?rim+"_slab":steps(edge||dist<0?rim:slope,side,false);
            put(grid,x,y,z,true,mat);
            if(edge&&dist>=0)put(grid,x,y-1,z,true,steps(rim,reverse,true));
            if((j==0||j==len-1)&&dist>0)for(int k=a.y+a.h;k<y;k++)at(x,k,z,post+"_planks");
        }
    }
    void windows(Room a){
        for(int i=0;i<a.w;i++)for(int j=0;j<a.d;j++){
            boolean end=j==0||j==a.d-1,side=i==0||i==a.w-1;
            if(!(end||side))continue;
            int x=a.x+i,z=a.z+j;
            for(int k=0;k<a.h;k++){
                var b=grid.get(new Point(x,a.y+k,z));
                if(b==null)continue;
                if(has("windowPanes")&&b.material().equals("glass")){
                    if(measured&&k>=4&&k%4==2)at(x,a.y+k,z,post+"_planks");
                    else at(x,a.y+k,z,pane(end));
                }
                if(b.material().endsWith("_log"))at(x,a.y+k,z,post+"_log");
                if(measured&&k>=4&&k<=6&&((end&&(i==1||i==a.w-2))||(side&&(j==1||j==4||j==a.d-5||j==a.d-2))))
                    at(x,a.y+k,z,"stripped_"+post+"_log");
            }
            if(!measured||a.h<4)continue;
            if(end&&a.w>=6&&(i==1||i==a.w-2)&&has("shutterTrapdoors")){
                for(int k=1;k<=2;k++)free(x,a.y+k,z+(j==0?-1:1),trap(shutter,j==0?"north":"south"));
            }
            if(side&&a.d>=9&&(j==1||j==4||j==a.d-5||j==a.d-2)&&has("shutterTrapdoors")){
                for(int k=1;k<=2;k++)free(x+(i==0?-1:1),a.y+k,z,trap(shutter,i==0?"west":"east"));
            }
            if(j==0&&i>0&&i<a.w-1&&has("shrubs"))free(x,a.y,z-1,"sweet_berry_bush[age=1]");
            if(side&&(x==outerLeft||x==outerRight)&&has("roses")&&a.d>=9&&(j==0||j==a.d/2||j==a.d-1)){
                int flowerX=x+(i==0?-1:1);
                if(!grid.containsKey(new Point(flowerX,a.y,z))&&!grid.containsKey(new Point(flowerX,a.y+1,z))){
                    at(flowerX,a.y,z,"rose_bush[half=lower]");
                    at(flowerX,a.y+1,z,"rose_bush[half=upper]");
                }
            }
        }
    }
    void upper(Room a){
        int top=a.y+a.h-1;
        for(int i=1;i<a.w-1;i++){
            at(a.x+i,top,a.z,post+"_log[axis=x]");
            at(a.x+i,top,a.z+a.d-1,post+"_log[axis=x]");
            for(int j=1;j<a.d-1;j++)at(a.x+i,a.y+3,a.z+j,deck+"_planks");
        }
        for(int i:new int[]{0,a.w-1})for(int j=1;j<a.d-1;j++)
            if(j!=a.d/2)at(a.x+i,top,a.z+j,post+"_log[axis=z]");
        if(has("lanterns"))for(int i:new int[]{1,a.w-2})for(int j:new int[]{1,a.d-2})
            free(a.x+i,top-1,a.z+j,"lantern[hanging=true]");
    }
    void doors(Room a){
        if(a.h<2)return;
        int count=has("doubleDoors")&&a.w%2==0?2:1;
        for(int side=0;side<count;side++)for(int y=0;y<2;y++)
            at(a.x+a.w/2+side-(count-1),a.y+y,a.z,"oak_door[facing=south,half="+(y==0?"lower":"upper")+",hinge="+(side==0?"right":"left")+"]");
        if(a.bridge)for(int i=(a.w-1)/2;i<=a.w/2;i++)at(a.x+i,a.y+2,a.z,"stone_bricks");
    }
    void porch(Room a){
        int top=a.y+a.h,center=a.x+a.w/2;
        for(int i=1;i<a.w-1;i++)for(int j=0;j<a.d-1;j++)at(a.x+i,top,a.z+j,deck+"_planks");
        if(a.h>8||a.w<8)return;
        boolean twin=flags.has("entrance")&&flags.get("entrance").getAsString().equals("paired");
        if(twin){
            for(int side:new int[]{-1,1}){
                int rail=center+(side<0?-2:1);
                for(int k=0;k<=a.h;k++){
                    int z=a.z-a.h-1+k;
                    at(rail,a.y+k+1,z,steps(rim,"south",false));
                    for(int below=0;below<=k;below++)at(rail,a.y+below,z,"stone_bricks");
                    for(int lane=1;lane<=(a.w-6)/2;lane++)at(rail+lane*side,a.y+k,z,steps(stair,"south",false));
                }
                at(rail,top+1,a.z,"stone_brick_wall[up=true]");
                if(has("lanterns"))at(rail,top+2,a.z,"lantern");
                int pot=a.x+(side<0?0:a.w-1);
                if(has("flowerPots")){
                    at(pot,a.y,a.z-a.h,"flower_pot");
                    at(pot,a.y+1,a.z-a.h,"oak_leaves[persistent=true]");
                }
            }
            if(has("fence"))for(int x=center-1;x<=center;x++)at(x,top+1,a.z,"oak_fence_gate[facing=north]");
        }
        if(!twin&&flags.has("entrance")&&flags.get("entrance").getAsString().equals("single")){
            for(int k=0;k<=a.h;k++)for(int lane=1;lane<=2;lane++)
                at(a.x+lane,a.y+k,a.z-a.h-1+k,steps(stair,"south",false));
        }
        int back=a.z+a.d-1;
        if(has("fence"))for(int x=a.x;x<a.x+a.w;x++)at(x,top+1,back,"oak_fence[east=true,west=true]");
        if(has("portal"))for(int x=center-2;x<center+2;x++)for(int k=0;k<5;k++){
            boolean border=x==center-2||x==center+1||k==0||k==4;
            at(x,top+k,back,border?"obsidian":"nether_portal[axis=x]");
        }
    }
    void furnish(Room a,List<Room> rooms){
        int x=a.x,y=a.y,z=a.z,mid=x+a.w/2;
        if(a.bridge){
            if(has("storageChests"))for(int i=1;i<a.w-2;i++)for(int k=0;k<Math.min(a.h,3);k++)
                free(x+i,y+k,z+a.d-2,"chest[facing=north]");
            if(has("windowPanes")&&a.w>=8)for(int i=2;i<a.w-2;i++)for(int k=1;k<Math.min(a.h,3);k++)
                if(i!=3&&i!=a.w-4)at(x+i,y+k,z+a.d-1,pane(true));
            if(has("shutterTrapdoors")&&a.w>=8)for(int i:new int[]{1,3,a.w-4,a.w-2})for(int k=1;k<Math.min(a.h,3);k++)
                free(x+i,y+k,z+a.d,trap(shutter,"south"));
            return;
        }
        boolean left=a.x==rooms.stream().mapToInt(Room::x).min().orElseThrow();
        if(has("bookshelves")&&left){
            for(int i=1;i<a.w-1;i++){
                int n=Math.abs(i-a.w/2);
                for(int k=0;k<(n==1?3:n==0?1:2);k++)at(x+i,y+k,z+1,"bookshelf");
            }
            for(int i:new int[]{1,a.w-2}){
                at(x+i,y,z+2,"bookshelf");
                if(has("lanterns"))at(x+i,y+2,z+1,"lantern");
            }
            at(mid,y,z+3,"enchanting_table");
            at(x+1,y+1,z+2,"grindstone[face=floor,facing=south]");
            at(x+a.w-2,y+1,z+2,"anvil[facing=south]");
        }
        if(has("furnace")&&(!left||rooms.size()==1)){
            at(mid,y,z+1,"smoker[facing=south]");
            at(mid+1,y,z+1,"furnace[facing=south]");
            at(mid-1,y,z+1,"blast_furnace[facing=south]");
            if(has("lanterns"))at(mid,y+1,z+1,"lantern");
            at(x+1,y,z+1,steps(post,"north",false));
            at(x+a.w-2,y,z+1,"smithing_table");
            at(x+a.w-2,y+1,z+1,"brewing_stand");
            if(has("flowerPots"))at(mid+1,y+1,z+1,"potted_red_tulip");
            if(has("craftingTable"))at(x+1,y,z+a.d/2,"crafting_table");
        }
        if(a.h<8)return;
        if(has("beds")){
            int head=z+(has("headboard")?2:1);
            for(int i=mid-1;i<=mid;i++){
                if(has("headboard"))at(i,y+4,z+1,steps("quartz","north",false));
                at(i,y+4,head,"red_bed[part=head,facing=north]");
                at(i,y+4,head+1,"red_bed[part=foot,facing=north]");
            }
            if(has("carpet"))for(int j=head;j<=head+2;j++)for(int i=mid-1;i<=mid+1;i++)
                free(i,y+4,j,"red_carpet");
        }
        if(has("storageChests"))for(int i:new int[]{mid-2,mid+1})free(i,y+4,z+1,"chest[facing=south]");
    }
}
