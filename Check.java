package vbtest;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.world.level.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.core.registries.Registries;
import java.util.Locale;
public class Check implements ClientModInitializer {
 private int boot,t,y,x,z,setupTicks,doneTicks,reopenTicks;
 private boolean opened;
 public void onInitializeClient(){ClientTickEvents.END_CLIENT_TICK.register(this::tick);}
 void log(String s){System.out.println("VBTEST "+s);}
 void cmd(Minecraft m,String c){log(c);m.getConnection().sendCommand(c);}
 void shot(Minecraft m,String file){
  log("shot "+file);
  Screenshot.grab(m.gameDirectory,file+".png",m.gameRenderer.mainRenderTarget(),1,r->log(r.getString()));
 }
 void tick(Minecraft m) {
  if(!Boolean.getBoolean("vidbuild.isolated"))return;
  m.options.pauseOnLostFocus=false;
  if(++boot%200==0)log("tick="+t+" screen="+m.gui.screen()+" overlay="+m.gui.overlay());
  if(boot>42000){m.stop();return;}
  var screen=m.gui.screen();
  if(opened&&screen!=null&&screen.getTitle().getString().equals("VidBuild AI setup")){
   if(++reopenTicks==20){log("setup command reopened");shot(m,"setup-command");}
   if(reopenTicks==30)screen.onClose();
   return;
  }
  if(!opened&&screen!=null&&screen.getTitle().getString().equals("VidBuild AI setup")&&m.gui.overlay()==null){
   ++setupTicks;
   if(setupTicks==24)shot(m,"first-launch");
   if(setupTicks==35){
    boolean setup=Boolean.getBoolean("vb.setup");
    log("choosing setup "+setup);
    if(setup)((Button)screen.children().getFirst()).onPress(null);
    else screen.onClose();
   }
   if(setupTicks>35){
    var button=(Button)screen.children().getFirst();
    if(button.active&&++doneTicks==15){
     log("setup result "+button.getMessage().getString());shot(m,"setup-result");
    }
    if(doneTicks>=25){
     if(!button.getMessage().getString().equals("Done"))m.stop();else button.onPress(null);
    }
   }
   return;
  }
  if(!opened&&m.gui.screen() instanceof TitleScreen && m.gui.overlay()==null && boot>40) {
   opened=true;
   log("starting creative test");
   var settings=new LevelSettings("VidBuild Test",GameType.CREATIVE,new LevelSettings.DifficultySettings(Difficulty.PEACEFUL,false,false),true,WorldDataConfiguration.DEFAULT);
   m.createWorldOpenFlows().createFreshLevel("VidBuild Test",settings,new WorldOptions(321L,false,false),
    p->p.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),m.gui.screen());
   return;
  }
  if(!opened||m.player==null||m.level==null||!m.hasSingleplayerServer()||m.gui.screen()!=null||m.gui.overlay()!=null)return;
  if(t==0&&!m.player.onGround())return;
  boolean scan=Boolean.getBoolean("vb.inbox");
  if(scan && t==41 && !new java.io.File(m.gameDirectory,"config/vidbuild/last.json").exists())return;
  ++t;
  switch(t){
   case 10 -> {
    var b=m.player.blockPosition();x=b.getX();y=b.getY();z=b.getZ();
    log("spawn "+b);
    cmd(m,"tp @s ~ ~ ~ 0 0");
   }
   case 40 -> cmd(m,scan?"vidbuild inbox":"vidbuild load");
   case 42 -> cmd(m,String.format(Locale.ROOT,"tp @s %.1f %d %.1f 0 0",x+0.5,y,z+0.5));
   case 45 -> cmd(m,"time set day");
   case 48 -> {m.player.setYRot(0);m.player.setXRot(0);log("anchor "+m.player.blockPosition()+" "+m.player.getDirection());cmd(m,"vidbuild here");}
   case 50 -> cmd(m,"setblock "+(x+5)+" "+(y+9)+" "+(z-14)+" minecraft:stone");
   case 60 -> cmd(m,String.format(Locale.ROOT,"tp @s %.1f %.1f %.1f 10 13",x+5.5,y+10.0,z-13.5));
   case 105 -> cmd(m,"vidbuild review");
   case 120 -> {cmd(m,"vidbuild status");shot(m,"tracked");}
   case 121 -> cmd(m,"vidbuild estimate");
   case 125 -> cmd(m,"vidbuild inspect");
   case 130 -> cmd(m,"vidbuild materials");
   case 145 -> cmd(m,"vidbuild layer 1");
   case 150 -> cmd(m,String.format(Locale.ROOT,"tp @s %.1f %.1f %.1f 10 25",x+5.5,y+10.0,z-13.5));
   case 195 -> shot(m,"base");
   case 202 -> cmd(m,"vidbuild layer 3");
   case 204 -> cmd(m,String.format(Locale.ROOT,"tp @s %.1f %.1f %.1f 8.97 25.35",x+5.5,y+10.0,z-13.5));
   case 208 -> {m.player.setYRot(8.97f);m.player.setXRot(25.35f);cmd(m,"vidbuild inspect");}
   case 210 -> cmd(m,"setblock "+(x+2)+" "+(y+2)+" "+(z+5)+" minecraft:stone_brick_stairs[facing=north]");
   case 218 -> cmd(m,"vidbuild status");
   case 226 -> cmd(m,"setblock "+(x+2)+" "+(y+2)+" "+(z+5)+" minecraft:stone_brick_stairs[facing=south]");
   case 235 -> cmd(m,"vidbuild status");
   case 260 -> shot(m,"placed");
   case 280 -> cmd(m,"vidbuild hide");
   case 310 -> shot(m,"hidden");
   case 320 -> {cmd(m,"vidbuild show");cmd(m,"vidbuild all");cmd(m,String.format(Locale.ROOT,"tp @s %.1f %.1f %.1f 10 13",x+5.5,y+10.0,z-13.5));}
   case 345 -> cmd(m,"vidbuild wire");
   case 365 -> shot(m,"wire");
   case 375 -> cmd(m,"vidbuild blocks");
   case 385 -> cmd(m,"vidbuild opacity 28");
   case 405 -> shot(m,"dim");
   case 410 -> cmd(m,"vidbuild opacity 55");
   case 420 -> cmd(m,"vidbuild rotate");
   case 430,440,450 -> cmd(m,"vidbuild rotate");
   case 460 -> cmd(m,"vidbuild move 1 0 0");
   case 470 -> cmd(m,"vidbuild move -1 0 0");
   case 480 -> cmd(m,"vidbuild next");
   case 490 -> cmd(m,"vidbuild prev");
   case 500 -> cmd(m,"vidbuild all");
   case 505 -> cmd(m,"vidbuild at 10");
   case 525 -> shot(m,"foundation");
   case 528 -> cmd(m,"vidbuild at 22.8");
   case 558 -> shot(m,"planks");
   case 559 -> cmd(m,"vidbuild at 28");
   case 575 -> {shot(m,"walls28");cmd(m,"vidbuild at 48");}
   case 588 -> shot(m,"stairs");
   case 590 -> cmd(m,"vidbuild tracked");
   case 612 -> cmd(m,"vidbuild inspect");
   case 616 -> shot(m,"evidence");
   case 618 -> cmd(m,"vidbuild uncertain");
   case 634 -> {cmd(m,"vidbuild inspect");shot(m,"uncertain");}
   case 636 -> {cmd(m,"vidbuild at 90");log("memory "+(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())/1048576+" MB used, fps "+m.getFps());}
   case 657 -> {shot(m,"posts90");cmd(m,"vidbuild at 107");}
   case 684 -> {shot(m,"gable107");cmd(m,"vidbuild at 121");}
   case 706 -> {shot(m,"both121");cmd(m,"vidbuild estimate");}
   case 725 -> shot(m,"restored");
   case 726 -> cmd(m,"vidbuild materials");
   case 729 -> cmd(m,"vidbuild layer 10");
   case 742 -> shot(m,"roof");
   case 747 -> cmd(m,"vidbuild layer 6");
   case 766 -> shot(m,"rooms");
   case 775 -> cmd(m,"vidbuild all");
   case 790 -> cmd(m,"vidbuild demo");
   case 800 -> cmd(m,"vidbuild size 7 8 4 4");
   case 810 -> cmd(m,"vidbuild here");
   case 820 -> cmd(m,"vidbuild load");
   case 830 -> cmd(m,"vidbuild here");
   case 844 -> {cmd(m,"vidbuild tracked");cmd(m,"vidbuild layer 6");}
   case 864 -> {shot(m,"upper-layer");cmd(m,"vidbuild all");}
   case 875 -> cmd(m,String.format(Locale.ROOT,"tp @s %.1f %d %.1f 0 0",x+0.5,y,z+0.5));
   case 886 -> {m.player.setYRot(0);m.player.setXRot(0);cmd(m,"vidbuild here");}
   case 895 -> cmd(m,String.format(Locale.ROOT,"tp @s %.1f %.1f %.1f 10 13",x+5.5,y+10.0,z-13.5));
   case 1110 -> shot(m,"clean");
   case 1120 -> {
    cmd(m,"setblock "+(x+8)+" "+(y+3)+" "+(z-4)+" minecraft:stone");
    cmd(m,"setblock "+(x+2)+" "+(y+8)+" "+(z-4)+" minecraft:stone");
    cmd(m,"vidbuild at 107");
   }
   case 1126 -> cmd(m,String.format(Locale.ROOT,"tp @s %.1f %d %.1f 0 -5",x+8.5,y+4,z-3.5));
   case 1160 -> {shot(m,"left-close");cmd(m,"vidbuild at 121");}
   case 1165 -> cmd(m,String.format(Locale.ROOT,"tp @s %.1f %d %.1f 29 13",x+2.5,y+9,z-3.5));
   case 1200 -> shot(m,"right-close");
   case 1210 -> {if(!scan)cmd(m,"vidbuild setup");}
   case 1240 -> {log("complete");m.stop();}
  }
 }
}
