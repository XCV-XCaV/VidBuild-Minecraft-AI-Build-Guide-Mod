package vidbuild;
import com.mojang.blaze3d.vertex.*;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Resolve the player's own block models. Vertex data lives only until a mesh or resource reload. */
final class GhostRenderer {
    record Ghost(BlockPos pos,boolean roof,String material,int rotation){}
    record Face(BlockPos pos,BakedQuad quad){}
    record Chest(BlockPos pos,Direction facing){}
    record Mesh(List<Face> faces,List<Chest> chests){}
    static final Direction[] DIR=Direction.values();
    private static List<Ghost> last=List.of();
    private static BlockStateModelSet previous;
    private static Mesh cached;
    static BlockState state(String code,int turn){
        try{
            var local=BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK,code,false).blockState();
            return local.mirror(Mirror.FRONT_BACK).rotate(Rotation.values()[turn]);
        }catch(Exception e){throw new IllegalArgumentException("Unknown guide state "+code,e);}
    }
    static Mesh bake(List<Ghost> ghosts,BlockStateModelSet models){
        var byName=new HashMap<String,BlockState>();
        var solids=new HashSet<BlockPos>();
        var quads=new ArrayList<Face>();var chests=new ArrayList<Chest>();
        var parts=new HashMap<BlockState,List<BlockStateModelPart>>();
        for(var g:ghosts){
            BlockState s=byName.computeIfAbsent(g.material,key->state(key,g.rotation));
            if(s.isSolidRender())solids.add(g.pos);
        }
        for(var g:ghosts){
            var s=byName.get(g.material);
            if(s.is(Blocks.CHEST)){
                chests.add(new Chest(g.pos,s.getValue(BlockStateProperties.HORIZONTAL_FACING)));
                continue;
            }
            var list=parts.computeIfAbsent(s,block->{
                var items=new ArrayList<BlockStateModelPart>();
                models.get(block).collectParts(RandomSource.create(17L),items);
                return items;
            });
            for(var part:list){
                for(var q:part.getQuads(null))quads.add(new Face(g.pos,q));
                for(Direction dir:DIR)if(!solids.contains(g.pos.relative(dir)))
                    for(var q:part.getQuads(dir))quads.add(new Face(g.pos,q));
            }
        }
        return new Mesh(quads,chests);
    }
    static void submit(LevelSubmitContext ctx,List<Ghost> ghosts,int opacity){
        if(ghosts.isEmpty()){last=List.of();cached=null;previous=null;return;}
        var mc=Minecraft.getInstance();
        var models=mc.getModelManager().getBlockStateModelSet();
        if(ghosts!=last||models!=previous){
            cached=bake(ghosts,models);
            last=ghosts;previous=models;
        }
        Mesh mesh=cached;
        var atlas=mc.getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS);
        Vec3 eye=ctx.levelState().cameraRenderState.pos;
        ctx.submitNodeCollector().submitCustomGeometry(ctx.poseStack(),RenderTypes.entityTranslucentCull(atlas.location()),(pose,out)->{
            for(var f:mesh.faces){
                var q=f.quad;var n=q.direction();
                int c=switch(n){case UP->255;case DOWN->163;case NORTH,SOUTH->235;default->205;};
                var p=f.pos;
                float x=(float)(p.getX()-eye.x),y=(float)(p.getY()-eye.y),z=(float)(p.getZ()-eye.z);
                boolean tint=q.materialInfo().isTinted();
                for(int i=0;i<4;i++){
                    var v=q.position(i);long uv=q.packedUV(i);
                    out.addVertex(pose,x+v.x(),y+v.y(),z+v.z())
                        .setColor(tint?c*5/9:c,c,tint?c/3:c,opacity)
                        .setUv(UVPair.unpackU(uv),UVPair.unpackV(uv)).setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(0xF000F0).setNormal(pose,n.getStepX(),n.getStepY(),n.getStepZ());
                }
            }
        });
        if(!mesh.chests.isEmpty()){
            var tex=mc.getAtlasManager().get(Sheets.CHEST_REGULAR.single());
            ctx.submitNodeCollector().submitCustomGeometry(ctx.poseStack(),RenderTypes.entityTranslucentCull(tex.atlasLocation()),(pose,out)->{
                for(var chest:mesh.chests) chest(pose,out,eye,chest,tex,opacity);
            });
        }
    }
    static final int[][] INDEX={{0,2,3,1},{5,7,6,4},{4,6,2,0},{1,3,7,5},{4,0,1,5},{2,6,7,3}};
    // Chests use a block entity and have no static baked quads. Use their closed model dimensions.
    static void chest(PoseStack.Pose pose,VertexConsumer out,Vec3 eye,Chest chest,TextureAtlasSprite tex,int opacity){
        var p=chest.pos;var dir=chest.facing;
        float x=(float)(p.getX()-eye.x)+.5f,y=(float)(p.getY()-eye.y),z=(float)(p.getZ()-eye.z)+.5f;
        int dx=dir.getStepX(),dz=dir.getStepZ();
        for(int box=0;box<3;box++)for(int side=0;side<6;side++){
            int[] ids=INDEX[side];
            int nx=side==2?-1:side==3?1:0,ny=side==4?-1:side==5?1:0,nz=side==0?-1:side==1?1:0;
            int a=box==2?1:7,low=box==0?0:box==1?10:7,high=box==0?10:box==1?14:11;
            int u0=box==2?1:side==1?42:side==2?0:side==3?28:14;
            int v0=box==2?1:box==0?(side>=4?19:33):(side>=4?0:14);
            for(int i=0;i<4;i++){
                int v=ids[i];
                float localX=((v&1)==0?-a:a)/16f,localZ=(box==2?((v&4)==0?-8:-7):((v&4)==0?-7:7))/16f;
                float u=(u0+(i<2?0:2*a))/64f,t=(v0+((i==0||i==3)?(side>=4?2*a:high-low):0))/64f;
                out.addVertex(pose,x-localX*dz-localZ*dx,y+((v&2)==0?low:high)/16f,z+localX*dx-localZ*dz)
                    .setColor(255,255,255,opacity).setUv(tex.getU(u),tex.getV(t)).setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(0xF000F0).setNormal(pose,-nx*dz-nz*dx,ny,nx*dx-nz*dz);
            }
        }
    }
}
