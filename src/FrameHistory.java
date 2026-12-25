package vidbuild;

import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import static vidbuild.Tracker.*;

/** Sequential native-rate decode. Six binary image planes retain layout, colour,
 * relative illumination and edges. Every earlier descriptor participates, even
 * across cuts. A match alone never transfers coordinates between cameras. */
final class FrameHistory {
    static final int LIMIT=216000;
    record Image(long bright,long dark,long warm,long green,long edges,long light){
        int distance(Image b){
            return Long.bitCount(bright^b.bright)+Long.bitCount(dark^b.dark)+Long.bitCount(warm^b.warm)
                +Long.bitCount(green^b.green)+Long.bitCount(edges^b.edges)+Long.bitCount(light^b.light);
        }
        static Image of(byte[] rgb){
            int[] lum=new int[64],red=new int[64],green=new int[64],detail=new int[64],size=new int[64];
            int total=0;
            for(int v=0;v<H;v++){
                int last=0;
                for(int u=0;u<W;u++){
                    int i=3*(v*W+u),cell=(v*8/H)*8+u*8/W;
                    int r=rgb[i]&255,g=rgb[i+1]&255,b=rgb[i+2]&255,y=(r+2*g+b)>>2;
                    lum[cell]+=y;total+=y;red[cell]+=r-b;green[cell]+=g-r;size[cell]++;
                    if(u>0)detail[cell]+=Math.abs(y-last);
                    last=y;
                }
            }
            long hi=0,lo=0,wood=0,grass=0,edges=0,lit=0;
            for(int k=0;k<64;k++){
                long bit=1L<<k;int n=size[k];
                if(lum[k]>180*n)hi|=bit;
                if(lum[k]<105*n)lo|=bit;
                if(red[k]>48*n)wood|=bit;
                if(green[k]>12*n)grass|=bit;
                if(detail[k]>10*n)edges|=bit;
                if(lum[k]>total/(W*H)*n)lit|=bit;
            }
            return new Image(hi,lo,wood,grass,edges,lit);
        }
    }
    record Entry(Image image,long us,int nearest,int distance){}
    final ArrayList<Entry> frames=new ArrayList<>();
    long pairs;
    int returns;
    int add(byte[] rgb,long us)throws IOException{
        if(us<0||!frames.isEmpty()&&us<frames.getLast().us)throw new IOException("Invalid video presentation time");
        if(frames.size()>=LIMIT)throw new IOException("Too many source frames for history");
        var image=Image.of(rgb);
        int best=385,match=-1;
        // Keep the closest non-adjacent match. Ties favour the earliest observation.
        for(int i=0;i<frames.size();i++){
            var earlier=frames.get(i);
            int d=image.distance(earlier.image);pairs++;
            if(d<best&&us-earlier.us>=400000){best=d;match=i;}
        }
        if(best<=14)returns++;
        frames.add(new Entry(image,us,match,best));
        return frames.size()-1;
    }
    interface Visitor {void sample(int index,double tick,byte[] rgb);}
    void read(Path file,Visitor visitor)throws Exception{
        // PTS is obtained alongside the same frames, so even VFR footage and
        // duplicated timestamps need neither guessed FPS nor a frame-count header.
        var p=new ProcessBuilder(Tools.command("ffmpeg"),"-hide_banner","-nostats","-loglevel","info","-nostdin",
            "-protocol_whitelist","file","-format_whitelist","mov,matroska,webm,avi",
            "-i",file.toAbsolutePath().toString(),"-map","0:V:0",
            "-vf","scale=426:240:force_original_aspect_ratio=decrease,pad=426:240:(ow-iw)/2:(oh-ih)/2,settb=AVTB,setpts=PTS-STARTPTS,showinfo=checksum=0",
            "-fps_mode","passthrough","-an","-pix_fmt","rgb24","-f","rawvideo","pipe:1").start();
        var pts=new LinkedBlockingQueue<Long>();
        var timer=Thread.ofPlatform().daemon().start(()->{
            try{if(!p.waitFor(2400,TimeUnit.SECONDS))p.destroyForcibly();}catch(InterruptedException ignored){}
        });
        var timestamps=Thread.ofPlatform().daemon().start(()->{
            var regex=Pattern.compile("^\\[Parsed_showinfo_\\d+ @ [^\\]]+\\]\\s+n:\\s*(\\d+)\\s+pts:\\s*(-?\\d+)\\s");
            try(var lines=p.errorReader()){
                int next=0;
                for(String line;(line=lines.readLine())!=null;){
                    var m=regex.matcher(line);
                    if(!m.find())continue;
                    if(Integer.parseInt(m.group(1))!=next++)break;
                    pts.add(Long.parseLong(m.group(2)));
                }
            }catch(IOException|NumberFormatException ignored){}
            finally{pts.add(Long.MIN_VALUE);}
        });
        try(var stream=new BufferedInputStream(p.getInputStream(),262144)){
            byte[] rgb=new byte[W*H*3];
            for(;;){
                int n=stream.readNBytes(rgb,0,rgb.length);
                if(n==0)break;
                Long us=pts.poll(15,TimeUnit.SECONDS);
                if(n!=rgb.length||us==null||us==Long.MIN_VALUE)throw new IOException("Missing frame or presentation timestamp");
                visitor.sample(add(rgb,us),us*(FPS/1e6),rgb);
            }
            int code=p.waitFor();timestamps.join();
            if(code!=0||frames.isEmpty()||pts.size()!=1||pts.remove()!=Long.MIN_VALUE)
                throw new IOException("Source decode and timestamp counts disagree");
        }finally{timer.interrupt();p.destroyForcibly();}
    }
}
