package vidbuild;
import java.util.List;
final class Palette {
    static String read(com.google.gson.JsonObject p,String key,String fallback,List<String> allowed){
        if(!p.has(key))return fallback;
        String s=p.get(key).getAsString();
        if(!allowed.contains(s))throw new IllegalArgumentException("Unrecognized material");
        return s;
    }
    static final List<String> WALL=List.of("stone_bricks","cobblestone","oak_planks","spruce_planks","birch_planks","bricks","white_concrete","sandstone","deepslate_bricks","dark_oak_planks");
    static final List<String> ROOF=List.of("oak_planks","spruce_planks","dark_oak_planks","stone_bricks","deepslate_tiles","bricks","cobblestone","birch_planks","cherry_planks");
}
