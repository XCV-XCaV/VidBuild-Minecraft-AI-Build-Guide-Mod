package vidbuild;

import com.google.gson.*;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import static vidbuild.Tracker.*;

/** Revisit proposed events against native frames. No pixel correspondence is assumed
 * outside its registered camera path. The guide retains the legacy 30 Hz timebase. */
final class Review {
    final FrameHistory archive=new FrameHistory();
    final ArrayList<Samples> all=new ArrayList<>();
    private final Map<Site,List<Samples>> bySite=new HashMap<>();
    private int retimed,reviewed,repeat,visible,ambiguous,recovered,demoted;
    private long probes,rechecks;
    static final class Samples{
        final Trail path;
        int offset=-1,count;
        byte[] values=new byte[64];
        Samples(Trail p){path=p;}
        void add(int index,double tick,byte[] rgb){
            if(offset<0)offset=index;
            if(count==values.length)values=Arrays.copyOf(values,count*2);
            values[count++]=(byte)path.percent(rgb,path.at(tick));
        }
        boolean hit(int i){return i>=0&&i<count&&values[i]>=100*path.threshold()-.001;}
        boolean clear(int i){return i>=0&&i<count&&values[i]>=0&&values[i]<path.threshold()*45;}
    }
    Review(List<Trail> paths){
        for(var p:paths){
            var s=new Samples(p);all.add(s);
            bySite.computeIfAbsent(p.site(),_->new ArrayList<>()).add(s);
        }
        all.sort(Comparator.comparingInt(a->a.path.start()));
    }
    int cursor;
    final List<Samples> active=new ArrayList<>();
    void accept(int index,double tick,byte[] rgb){
        while(cursor<all.size()&&all.get(cursor).path.start()<=tick+.0001)active.add(all.get(cursor++));
        active.removeIf(a->tick>=a.path.end()+1-.0001);
        for(var s:active){s.add(index,tick,rgb);probes++;}
    }
    long us(int index){return archive.frames.get(index).us();}
    double tick(int index){return us(index)*.00003;}
    // A temporal step must beat competing steps and a prior view of an already-built
    // block. A matching older image only votes at the same reprojected site.
    int transition(Samples s,int guess){
        int n=s.count,at=-1;
        double best=-1;
        int[] positive=new int[n+1],negative=new int[n+1],prior=new int[n+1];
        for(int i=0;i<n;i++){
            var f=archive.frames.get(i+s.offset);
            int prev=f.nearest()-s.offset;
            boolean matched=f.distance()<=14&&prev>=0&&prev<i;
            if(matched)rechecks++;
            positive[i+1]=positive[i]+(s.hit(i)?1:0);
            negative[i+1]=negative[i]+(s.clear(i)?1:0);
            // One earlier flash cannot establish occupancy. Require a stable
            // neighbourhood around the older match, strictly before this frame.
            int votes=0;
            if(matched&&s.hit(i)&&s.hit(prev))
                for(int j=Math.max(0,prev-2);j<Math.min(i,prev+3);j++)if(s.hit(j))votes++;
            prior[i+1]=prior[i]+(votes>=3?1:0);
        }
        int left=0,right=0;
        for(int i=0;i<n;i++){
            long now=us(i+s.offset);
            double dist=Math.abs(tick(i+s.offset)-guess);
            if(dist>3.01||!s.hit(i))continue;
            while(left<i&&now-us(left+s.offset)>270000)left++;
            while(right<n&&us(right+s.offset)-now<240000)right++;
            int before=i-left,after=right-i;
            if(before<3||after<3||now-us(s.offset+left)<65000||us(s.offset+right-1)-now<65000)continue;
            double blank=(negative[i]-negative[left])/(double)before;
            double solid=(positive[right]-positive[i])/(double)after;
            if(blank<.55||solid<.72||!s.hit(i+1))continue;
            int leading=positive[i],following=positive[n]-positive[i];
            double past=leading/(double)i,future=following/(double)(n-i);
            double echo=(prior[right]-prior[i])/(double)after;
            // A close earlier match with the same material is evidence against
            // a new placement. Do not promote a reappearance after an occlusion.
            if(echo>.55||past>.64||future<.28)continue;
            double score=blank+solid+.4*(future-past)-.45*echo-.032*dist;
            if(score>best){best=score;at=i;}
        }
        return at;
    }
    static Site key(JsonObject j){return new Site(j.get("x").getAsInt(),j.get("y").getAsInt(),j.get("z").getAsInt());}
    // A missing section of a verified upright or a weak deck proposal may be
    // recovered only from its own clear, lasting change. Previously accepted
    // neighbours constrain the time, never substitute for the measurement.
    void recover(ArrayList<JsonObject> timeline,JsonArray weak,Set<Site> seen){
        var stable=new HashMap<Site,JsonObject>();
        var candidates=new HashMap<Site,JsonObject>();
        for(var e:timeline)if(e.has("sourceFrame"))stable.put(key(e),e);
        for(var el:weak){
            var e=el.getAsJsonObject();
            if(e.get("view").getAsString().equals("deck"))candidates.put(key(e),e);
        }
        for(var s:all){
            var p=s.path;var k=p.site();boolean post=p.view().equals("post-candidate");
            if(seen.contains(k)||s.count<9||(!post&&(!p.view().equals("deck")||!candidates.containsKey(k))))continue;
            var times=new ArrayList<Integer>();
            int[][] offsets=post?new int[][]{{0,1,0},{0,-1,0}}:new int[][]{{0,0,1},{0,0,-1},{1,0,0},{-1,0,0}};
            for(var d:offsets){
                var neighbor=stable.get(new Site(k.x()+d[0],k.y()+d[1],k.z()+d[2]));
                if(neighbor!=null&&neighbor.get("block").getAsString().equals(p.block())
                    &&neighbor.get("view").getAsString().equals(post?"post":"deck"))
                    times.add(neighbor.get("frame").getAsInt());
            }
            if(times.size()<2)continue;
            int index=-1,score=0,best=0;
            for(int i=s.count-1;i>=0;i--){
                score+=s.hit(i)?1:-2;
                if(score>best){index=i;best=score;}
            }
            if(index<4||best<5)continue;
            int first=transition(s,round(tick(s.offset+index)));
            if(first<4)continue;
            int clear=0,hits=0;
            for(int i=0;i<first;i++)if(s.clear(i))clear++;
            for(int i=first;i<s.count;i++)if(s.hit(i))hits++;
            if(clear<first*.7||hits<.83*(s.count-first)||hits<6)continue;
            int at=first+s.offset,frame=round(tick(at)),pixel=p.at(tick(at));
            if(times.stream().filter(t->Math.abs(t-frame)<=(post?3:18)).count()<2)continue;
            var e=new Gson().toJsonTree(new Event(frame,k.x(),k.y(),k.z(),p.block(),post?"post":"deck",pixel%W,pixel/W,hits,
                "place","observed",68,Math.max(0,round(tick(at-1))))).getAsJsonObject();
            e.addProperty("sourceFrame",at);e.addProperty("sourceUs",us(at));
            e.addProperty("checked",s.count);e.addProperty("matching",hits);e.addProperty("review","recovered");
            seen.add(k);timeline.add(e);recovered++;visible++;reviewed++;
        }
    }
    void check(JsonObject e,boolean repeated){
        if(!e.get("action").getAsString().equals("place"))return;
        int guess=e.get("frame").getAsInt();
        var paths=bySite.get(key(e));if(paths==null)return;
        Samples source=null;
        String view=e.get("view").getAsString(),id=e.get("block").getAsString();
        for(var s:paths)if(s.count>0&&s.path.view().equals(view)&&s.path.block().equals(id)
            &&guess>=s.path.start()&&guess<=s.path.end()){source=s;break;}
        if(source==null)return;
        var s=source;
        reviewed++;
        int total=0,hits=0,other=0;
        for(var p:paths){
            if(p!=s&&(p.path.start()<=s.path.end()||!p.path.block().equals(id)||repeated))continue;
            int good=0,clear=0,run=0,streak=0;
            for(int i=0;i<p.count;i++){
                if(p.values[i]>=0)clear++;
                if(p.hit(i)){good++;streak=Math.max(streak,++run);}else run=0;
            }
            if(p!=s){
                if(streak<5||good<clear*.65)continue;
                other++;
            }
            hits+=good;total+=clear;
        }
        e.addProperty("checked",total);e.addProperty("matching",hits);
        if(other>0){e.addProperty("laterViews",other);repeat++;}
        int ai=e.get("confidence").getAsInt();
        String status=e.get("status").getAsString();
        int first=transition(s,guess);
        // Previously visible objects and replacement histories cannot be dated from
        // a newly exposed colour patch. Keep independent geometry confirmations.
        boolean witnessed=first>=0&&!repeated&&!status.equals("seen");
        if(witnessed){
            int index=s.offset+first;
            int when=round(tick(index));
            if(guess!=when){retimed++;e.addProperty("proposalFrame",guess);}
            int px=s.path.at(tick(index));
            e.addProperty("u",px%W);e.addProperty("v",px/W);
            e.addProperty("sourceFrame",index);e.addProperty("sourceUs",us(index));
            e.addProperty("frame",when);
            e.addProperty("early",Math.max(0,Math.min(when,(int)Math.floor(tick(index-1)+.0001))));
            e.addProperty("review","transition");
            ai+=4;visible++;
        }else{
            // If a stable original run precedes a later appearance, a colour
            // transition by itself cannot prove the placement time.
            int leading=0,early=0,near=0;
            for(int i=0;i<s.count;i++){
                double t=tick(s.offset+i);
                if(t<guess-6){early++;if(s.hit(i))leading++;}
                if(Math.abs(t-guess)<10&&s.hit(i))near++;
            }
            if(!repeated&&early>=6&&leading>.7*early&&status.equals("observed")){
                e.addProperty("status","seen");e.addProperty("early",0);ai-=7;
            }
            if(near<3){ambiguous++;ai-=9;e.addProperty("review","limited");}
            else e.addProperty("review","visibility");
        }
        if(other>0){ai+=6;if(!repeated)e.addProperty("status","confirmed");}
        e.addProperty("confidence",Math.clamp(ai,1,98));
    }
    static String run(Path file,JsonObject root,List<Trail> paths,Consumer<String> note)throws Exception{
        var r=new Review(paths);
        note.accept("Rechecking every original frame against earlier views…");
        r.archive.read(file,(index,tick,rgb)->{
            r.accept(index,tick,rgb);
            if((index+1)%3000==0)note.accept("Reviewed "+(index+1)+" source frames.");
        });
        return r.finish(root,note);
    }
    String finish(JsonObject root,Consumer<String> note){
        var trace=root.getAsJsonObject("tracking");
        var timeline=new ArrayList<JsonObject>();
        var seen=new HashSet<Site>();var repeated=new HashSet<Site>();
        for(var o:trace.getAsJsonArray("events")){
            var e=o.getAsJsonObject();timeline.add(e);
            if(!seen.add(key(e)))repeated.add(key(e));
        }
        for(var e:timeline)check(e,repeated.contains(key(e)));
        var uncertain=new JsonArray();
        var old=trace.getAsJsonArray("uncertain");
        recover(timeline,old,seen);
        for(var o:old)if(!seen.contains(key(o.getAsJsonObject())))uncertain.add(o);
        var layout=new Tracker(root);
        for(var iter=timeline.iterator();iter.hasNext();){
            var e=iter.next();var k=key(e);
            if(repeated.contains(k)||!e.has("review")||!e.get("review").getAsString().equals("limited")
                ||!e.get("view").getAsString().equals("voxel")||e.get("status").getAsString().equals("confirmed"))continue;
            if(k.x()>=0&&k.z()>=0&&k.x()<layout.width&&k.z()<layout.depth)continue;
            e.addProperty("status","uncertain");e.addProperty("confidence",Math.min(35,e.get("confidence").getAsInt()));
            uncertain.add(e);iter.remove();demoted++;
        }
        trace.add("uncertain",uncertain);
        timeline.sort(Comparator.comparingInt(e->e.get("frame").getAsInt()));
        var out=new JsonArray();timeline.forEach(out::add);trace.add("events",out);
        var report=new JsonObject();
        report.addProperty("sourceFrames",archive.frames.size());
        report.addProperty("priorComparisons",archive.pairs);
        report.addProperty("similarEarlierFrames",archive.returns);
        report.addProperty("sampledPatches",probes);
        report.addProperty("earlierPatchChecks",rechecks);
        report.addProperty("reviewed",reviewed);
        report.addProperty("timed",visible);
        report.addProperty("retimed",retimed);
        report.addProperty("laterViews",repeat);
        report.addProperty("limited",ambiguous);
        report.addProperty("recovered",recovered);
        report.addProperty("demoted",demoted);
        trace.add("review",report);
        if(Boolean.getBoolean("vidbuild.trace"))System.out.println(report);
        note.accept("Rechecked "+reviewed+" block positions. Refined "+retimed+" timestamps.");
        return root.toString();
    }
}
