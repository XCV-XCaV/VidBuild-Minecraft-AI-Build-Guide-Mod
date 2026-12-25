package vidbuild;
import com.google.gson.*;
import java.util.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** Detect enclosed grassy rooms separated by paths, trenches or masonry.
 * Fit the pixel pitch jointly to opposing inside edges and one-block dividers.
 * Only accept a grid supported by at least two independently sampled frames.
 */
final class Survey {
    record Room(int left,int top,int right,int bottom) {
        int w(){return right-left;}
        int h(){return bottom-top;}
    }
    record Wing(int x,int z,int width,int depth){}
    record Layout(List<Wing> wings,double error,double time){}
    private static int round(double v){return (int)Math.round(v);}
    private static double residual(double v){return Math.abs(v-round(v));}
    static List<Room> rooms(BufferedImage frame){
        int w=frame.getWidth(),h=frame.getHeight(),n=w*h;
        int[] pixels=frame.getRGB(0,0,w,h,null,0,w);
        boolean[] grass=new boolean[n];
        for(int i=w;i<n-w;i++){
            int c=pixels[i],r=c>>16&255,g=c>>8&255,b=c&255;
            grass[i]=i%w!=0&&i%w!=w-1&&g>=r+8&&g>b+18&&g>43;
        }
        var boxes=new ArrayList<Room>();
        int[] q=new int[n], steps={1,-1,w,-w};
        for(int i=w;i<n-w;i++)if(grass[i]){
            int l=w,t=h,r=0,b=0,last=1;
            grass[i]=false;q[0]=i;
            for(int k=0;k<last;k++){
                int pos=q[k],x=pos%w,y=pos/w;
                l=Math.min(x,l); r=Math.max(x+1,r);t=Math.min(y,t);b=Math.max(y+1,b);
                for(int step:steps)if(grass[pos+step]){grass[pos+step]=false;q[last++]=pos+step;}
            }
            if(l<3||r>w-3||t<3||b>h-3||r-l<.05*w||b-t<.09*h||last<n*.009)continue;
            if(last>=.88*(r-l)*(b-t))boxes.add(new Room(l,t,r,b));
        }
        boxes.sort(Comparator.comparingInt(Room::left).thenComparingInt(Room::top));
        return boxes;
    }
    static Layout fit(List<Room> rooms,double time){
        if(rooms.size()<2||rooms.size()>8)return null;
        List<Integer> gaps=new ArrayList<>();
        for(int i=0;i<rooms.size();i++)for(int j=i+1;j<rooms.size();j++){
            Room a=rooms.get(i),b=rooms.get(j);
            int ox=Math.min(a.right,b.right)-Math.max(a.left,b.left);
            int oy=Math.min(a.bottom,b.bottom)-Math.max(a.top,b.top);
            if(oy>Math.min(a.h(),b.h())*.35&&-ox>=4&&-ox<Math.min(a.w(),b.w())*.55)gaps.add(-ox);
            if(ox>Math.min(a.w(),b.w())*.35&&-oy>=4&&-oy<Math.min(a.h(),b.h())*.55)gaps.add(-oy);
        }
        if(gaps.size()<rooms.size()-1)return null;
        int left=rooms.getFirst().left,base=rooms.stream().mapToInt(Room::bottom).max().orElseThrow();
        gaps.sort(null);
        double seed=gaps.get(gaps.size()/2),best=.215,scale=0;
        for(double pitch=seed*.73;pitch<=seed*1.35;pitch+=.015){
            double err=0;
            for(Room a:rooms) {
                err+=residual(a.w()/pitch)+residual(a.h()/pitch)
                    +residual((a.left-left)/pitch)+residual((base-a.bottom)/pitch);
            }
            for(int gap:gaps)err+=2*Math.abs(gap/pitch-1);
            err/=4*rooms.size()+2*gaps.size();
            if(err<best){best=err;scale=pitch;}
        }
        if(scale==0)return null;
        var wings=new ArrayList<Wing>();
        for(Room a:rooms){
            Wing b=new Wing(round((a.left-left)/scale),round((base-a.bottom)/scale),round(a.w()/scale)+2,round(a.h()/scale)+2);
            if(b.width<4||b.depth<4||b.width>48||b.depth>48||b.x>48||b.z>48)return null;
            wings.add(b);
        }
        for(Wing a:wings){
            boolean touches=false;
            for(Wing b:wings)if(a!=b){
                int x=Math.min(a.x+a.width,b.x+b.width)-Math.max(a.x,b.x);
                int z=Math.min(a.z+a.depth,b.z+b.depth)-Math.max(a.z,b.z);
                if(x>1&&z>1)return null;
                if(Math.min(x,z)==1&&Math.max(x,z)>1)touches=true;
            }
            if(!touches)return null;
        }
        return new Layout(List.copyOf(wings),best,time);
    }
    static BufferedImage frame(Path path,double seconds,int size)throws Exception{
        byte[] data=Vision.run("ffmpeg","-v","error","-nostdin","-protocol_whitelist","file","-format_whitelist","mov,matroska,webm,avi",
            "-ss",String.format(Locale.ROOT,"%.3f",seconds),"-i",path.toAbsolutePath().toString(),"-map","0:V:0","-frames:v","1",
            "-vf","scale="+size+":"+size+":force_original_aspect_ratio=decrease","-f","image2pipe","-vcodec","png","pipe:1");
        var img=ImageIO.read(new ByteArrayInputStream(data));
        if(img==null)throw new IOException("Unreadable frame");
        return img;
    }
    static Layout find(Path file,double seconds)throws Exception{
        var votes=new HashMap<List<Wing>,Integer>();
        var layouts=new ArrayList<Layout>();
        for(double f:new double[]{.009,.021,.033,.045,.057,.069,.081,.093,.105,.12,.15,.20,.26,.33}) {
            double sec=seconds*f;
            List<Room> boxes;
            try{boxes=rooms(frame(file,sec,640));}catch(IOException ex){continue;}
            var layout=fit(boxes,sec);
            if(Boolean.getBoolean("vidbuild.measure"))System.out.println(sec+" "+boxes+" => "+layout);
            if(layout!=null) {
                votes.merge(layout.wings(),1,Integer::sum);
                layouts.add(layout);
            }
        }
        return layouts.stream().filter(l->votes.get(l.wings)>=2)
            .max(Comparator.comparingDouble(l->votes.get(l.wings)*l.wings.size()-l.error)).orElse(null);
    }

    static JsonObject styleSchema(){
        Map<String,Object> fields=new LinkedHashMap<>();
        fields.put("stories",Map.of("type","integer","minimum",1,"maximum",5));
        fields.put("roof",Map.of("type","string","enum",List.of("gable","hip","cross","flat","open")));
        fields.put("lower",Map.of("type","string","enum",Palette.WALL));
        fields.put("upper",Map.of("type","string","enum",Palette.WALL));
        fields.put("roofMaterial",Map.of("type","string","enum",Palette.ROOF));
        fields.put("windows",Map.of("type","boolean"));
        return new Gson().toJsonTree(Map.of("type","object","properties",fields,"required",fields.keySet(),"additionalProperties",false)).getAsJsonObject();
    }
    // Compare the body of the facade to the width measured in the overhead plan.
    // Reject close-ups, off-center views and weak silhouettes.
    static int elevation(BufferedImage img,Layout grid,String roof) {
        int w=img.getWidth(),h=img.getHeight();
        int[] col=new int[w],row=new int[h];
        for(int y=h/6;y<h*4/5;y++)for(int x=0;x<w;x++){
            int c=img.getRGB(x,y),r=c>>16&255,g=c>>8&255,b=c&255;
            if(r>b+9&&r>=g&&r>38){col[x]++;row[y]++;}
        }
        int peak=Arrays.stream(col).max().orElse(0);
        if(peak<.15*h)return 0;
        int l=0,r=w-1;
        while(l<w-1&&col[l]<peak*.48)l++;
        while(r>0&&col[r]<peak*.48)r--;
        double span=r-l+1;
        if(span<w*.24||span>w*.85||Math.abs(l+r-w)>w*.12)return 0;
        int top=h/6,base=h*4/5-1;
        while(top<base&&row[top]<span*.08)top++;
        while(base>top&&row[base]<span*.45)base--;
        if(top<=h/6||base>=h*4/5-1||base-top<.20*h)return 0;
        int blocks=grid.wings.stream().mapToInt(a->a.x+a.width).max().orElseThrow();
        int rise=switch(roof){
            case "gable","hip" -> (grid.wings.getFirst().width+1)/2;
            case "cross" -> (grid.wings.getFirst().depth+1)/2;
            default -> 0;
        };
        double floors=((base-top+1)*blocks/span-rise)/4;
        return floors>=.65&&floors<5.4?round(floors):0;
    }
    static String assemble(Layout layout,JsonObject style) {
        var rooms=layout.wings;
        int levels=Math.clamp(style.get("stories").getAsInt(),1,5);
        String roof=style.get("roof").getAsString();
        var parts=new JsonArray();
        int span=rooms.stream().mapToInt(a->a.x+a.width).max().orElseThrow();
        Wing middle=rooms.stream().min(Comparator.comparingInt(a->Math.abs(a.x*2+a.width-span))).orElseThrow();
        for(Wing a:rooms) {
            boolean between=a==middle && rooms.stream().anyMatch(b->b.x<a.x&&b.z<a.z)
                && rooms.stream().anyMatch(b->b.x>a.x&&b.z<a.z);
            int stories=between?Math.max(1,levels-1):levels;
            String type=between?"flat":roof;
            JsonObject p=style.deepCopy();
            p.addProperty("x",a.x);p.addProperty("z",a.z);p.addProperty("y",0);
            p.addProperty("width",a.width);p.addProperty("depth",a.depth);
            p.addProperty("height",stories*4-(type.equals("flat")?1:0));
            p.addProperty("shape","box");p.addProperty("roof",type);
            p.addProperty("rise",switch(type){
                case "flat" -> 1;case "open" -> 0;case "cross" -> (a.depth+1)/2;
                case "hip" -> (Math.min(a.depth,a.width)+1)/2;default -> (a.width+1)/2;
            });
            p.addProperty("door",a==middle);p.addProperty("recess",between);
            p.addProperty("stories",stories);
            parts.add(p);
        }
        JsonObject out=new JsonObject();out.add("parts",parts);out.addProperty("measured",true);
        return out.toString();
    }
}
