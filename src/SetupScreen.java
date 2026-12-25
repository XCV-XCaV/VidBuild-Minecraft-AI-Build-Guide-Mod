package vidbuild;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** A single opt-in before downloading any external software. The render thread
 * only reads progress. Installation and model access run on a worker. */
final class SetupScreen extends Screen {
    final Screen parent;
    final Consumer<Boolean> decision;
    final Supplier<String> status;
    final Supplier<Boolean> busy;
    boolean started;
    Button primary,secondary;
    SetupScreen(Screen parent,Consumer<Boolean> decision,Supplier<String> status,Supplier<Boolean> busy){
        super(Component.literal("VidBuild AI setup"));
        this.parent=parent;this.decision=decision;this.status=status;this.busy=busy;
        started=busy.get();
    }
    @Override protected void init(){
        int x=width/2,y=height/2+58;
        primary=addRenderableWidget(Button.builder(Component.literal("Set up AI"),_->{
            if(busy.get())return;
            if(started&&done()){leave();return;}
            started=true;decision.accept(true);refresh();
        }).bounds(x-135,y,131,20).build());
        secondary=addRenderableWidget(Button.builder(Component.literal("Skip for now"),_->onClose())
            .bounds(x+4,y,131,20).build());
        refresh();
    }
    boolean done(){return "AI ready".equals(status.get());}
    void refresh(){
        if(!started)return;
        primary.active=!busy.get();
        primary.setMessage(Component.literal(busy.get()?"Setting up...":done()?"Done":"Retry"));
        primary.setX(width/2-(done()&&!busy.get()?65:135));
        secondary.setVisible(!done()||busy.get());
        secondary.setMessage(Component.literal(busy.get()?"Run in background":"Close"));
    }
    @Override public void tick(){refresh();}
    private void leave(){Minecraft.getInstance().gui.setScreen(parent);}
    @Override public void onClose(){if(!started)decision.accept(false);leave();}
    @Override public void extractRenderState(GuiGraphicsExtractor g){
        int x=width/2,y=height/2;
        g.fill(x-147,y-88,x+147,y+89,0xf0141c29);
        g.fill(x-147,y-88,x+147,y-86,0xff56dac3);
        g.centeredText(font,"VIDBUILD    /    1.7",x,y-74,0xff65e4cf);
        g.centeredText(font,started?(done()?"Local AI is ready":"Local AI setup"):"Set up local video analysis?",x,y-55,0xffffffff);
        if(!started){
            String tools=Tools.PORTABLE?"Install missing FFmpeg, FFprobe and Ollama from GitHub, then get Gemma 3 4B from Ollama.":"Install FFmpeg, FFprobe and Ollama on PATH first. VidBuild can download Gemma 3 4B from Ollama.";
            g.textWithWordWrap(font,Component.literal(tools+" Existing tools are reused. "+(Tools.PORTABLE?"Allow 6 GB of downloads and 8 GB free.":"Allow 4 GB free.")+" Videos stay on this PC."),x-132,y-34,264,0xffe0ebf5);
            g.centeredText(font,"Optional  /  Run /vidbuild setup later",x,y+37,0xffa8c1d6);
        }else{
            if(done()){
                g.centeredText(font,"FFmpeg and FFprobe verified",x,y-20,0xffe0ebf5);
                g.centeredText(font,"Gemma 3 4B vision verified in Ollama",x,y-4,0xffe0ebf5);
                g.fill(x-96,y+17,x+96,y+19,0xff65e4cf);
            }else g.textWithWordWrap(font,Component.literal(status.get()),x-130,y-29,260,0xffe0ebf5);
            if(busy.get()){
                int step=(int)(System.currentTimeMillis()/12%430);
                g.fill(x-130,y+12,x+130,y+15,0xff364456);
                int l=x-130+Math.min(step,430-step);
                g.fill(l,y+12,l+45,y+15,0xff65e4cf);
            }
            g.centeredText(font,done()?"In a world, use /vidbuild import":"Saved guides still work offline.",x,y+35,0xffa8c1d6);
        }
        super.extractRenderState(g);
    }
}
