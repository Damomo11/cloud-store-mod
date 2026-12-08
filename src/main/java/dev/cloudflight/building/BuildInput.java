package dev.cloudflight.building;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.FlightClient;
import dev.cloudflight.compat.MinecraftCompat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;

/** Blocks physical game input while leaving the builder's ordinary API input intact. */
public final class BuildInput {
    private static KeyMapping resumeKey,backgroundKey;
    private static boolean installed,wasLocked;
    private static boolean background=true;
    private static Boolean savedFocusPause;
    private BuildInput() {}
    public static void install(){
        if(installed || !BuildProjects.supported())return;installed=true;BuildProjects.install();
        var category=KeyMapping.Category.register(Identifier.fromNamespaceAndPath("flight_console","building"));
        resumeKey=KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flight_console.build_resume",MinecraftCompat.keyboard(),InputConstants.KEY_F7,category));
        backgroundKey=KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flight_console.build_background",MinecraftCompat.keyboard(),InputConstants.KEY_F9,category));
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            boolean active=locked();
            if(active){if(savedFocusPause==null)savedFocusPause=mc.options.pauseOnLostFocus;mc.options.pauseOnLostFocus=false;}
            else if(savedFocusPause!=null){mc.options.pauseOnLostFocus=savedFocusPause;savedFocusPause=null;}
            if(active && !wasLocked){
                background=true;
                KeyMapping.releaseAll();GhastBuilder.record("manual_input_locked",java.util.Map.of("exit","Esc","resume",resumeLabel(),"background",backgroundLabel()));
                GhastBuilder.report("自动建造中，鼠标已释放；移动、点击和滚轮不会影响游戏。按 Esc 暂停并恢复手动操作，"+backgroundLabel()+" 可切换鼠标锁定。");
            }
            if(background() && mc.mouseHandler.isMouseGrabbed())mc.mouseHandler.releaseMouse();
            if(active && !background && MinecraftCompat.screen(mc)!=null && mc.isWindowActive() && !mc.getWindow().isIconified() && !mc.mouseHandler.isMouseGrabbed()) {
                mc.mouseHandler.grabMouse();KeyMapping.releaseAll();
            }
            if(!active && wasLocked){
                if(MinecraftCompat.screen(mc)!=null)mc.mouseHandler.releaseMouse();
                else if(mc.player!=null&&mc.isWindowActive()&&!mc.getWindow().isIconified())mc.mouseHandler.grabMouse();
            }
            wasLocked=active;
            while(resumeKey.consumeClick())if(!active && MinecraftCompat.screen(mc)==null)resume();
            while(backgroundKey.consumeClick())if(active)toggleBackground();
        });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("flight_console","build_controls"),(graphics,delta)->render(graphics));
    }
    public static boolean locked(){return dev.cloudflight.compat.PrinterCapabilities.supported() && Minecraft.getInstance().player!=null && GhastBuilder.active();}
    public static KeyMapping resumeKey(){return resumeKey;}
    public static String resumeLabel(){return resumeKey==null?"F7":resumeKey.getTranslatedKeyMessage().getString();}
    public static boolean background(){return background && locked();}
    public static String backgroundLabel(){return backgroundKey==null?"F9":backgroundKey.getTranslatedKeyMessage().getString();}
    private static void toggleBackground(){
        background=!background;var mc=Minecraft.getInstance();
        if(background){if(savedFocusPause==null)savedFocusPause=mc.options.pauseOnLostFocus;mc.options.pauseOnLostFocus=false;mc.mouseHandler.releaseMouse();}
        else if(MinecraftCompat.screen(mc)==null && mc.isWindowActive() && !mc.getWindow().isIconified())mc.mouseHandler.grabMouse();
        GhastBuilder.record("background_control",java.util.Map.of("enabled",background,"key",backgroundLabel()));
        GhastBuilder.report(background?"鼠标已释放，可切换到其他应用；移动、点击和滚轮不会影响游戏，Esc 暂停。":"鼠标已锁定，人工输入仍被拦截；按 Esc 暂停后恢复手动操作。");
    }
    public static boolean key(int action,KeyEvent event){
        if(action==InputConstants.PRESS&&event.key()==InputConstants.KEY_ESCAPE&&BuildAutoResume.cancelWaiting())return true;
        if(action==InputConstants.PRESS && backgroundKey!=null && backgroundKey.matches(event) && locked()){toggleBackground();return true;}
        if(!locked()) {
            if(action==InputConstants.PRESS && resumeKey!=null && resumeKey.matches(event)
                    && MinecraftCompat.screen(Minecraft.getInstance())==null && Minecraft.getInstance().player!=null) {
                resume();return true;
            }
            return false;
        }
        if(action==InputConstants.PRESS && event.key()==InputConstants.KEY_ESCAPE) {
            GhastBuilder.pause("玩家按 Esc 退出自动搭建");KeyMapping.releaseAll();
        }else if(action==InputConstants.PRESS && event.key()==InputConstants.KEY_F8) {
            FlightClient.instance().stop();KeyMapping.releaseAll();
        }
        return true;
    }
    private static void resume(){
        try{BuildProjects.resumeSelected();}
        catch(Exception error){GhastBuilder.report("无法恢复建筑 · "+FlightClient.message(error)+"。请打开自动建造页查看检查项与处理建议。");}
    }
    private static void render(GuiGraphicsExtractor g){
        var mc=Minecraft.getInstance();if(mc.player==null || mc.level==null || !locked()&&!BuildAutoResume.waiting() || MinecraftCompat.screen(mc)!=null)return;
        var project=BuildAutoResume.waiting()?BuildProjects.selected():BuildProjects.running();
        if(project==null || !project.scope().equals(BuildProjects.scope()))return;
        String title="自动搭建 · "+project.name();
        String hint=(background?"鼠标自由 · ":"鼠标锁定 · ")+backgroundLabel()+(background?" 锁定鼠标":" 释放鼠标")+"  ·  Esc 暂停";
        var content=new java.util.ArrayList<String>();content.add(title);
        if(BuildAutoResume.waiting())content.add(BuildAutoResume.status());
        else if(GhastBuilder.logDirectory()!=null && project.journals().contains(GhastBuilder.logDirectory().toString()))content.addAll(GhastBuilder.progress());
        else content.add("当前 · "+project.status());
        content.add(hint);
        int longest=content.stream().mapToInt(mc.font::width).max().orElse(0);
        int w=Math.min(g.guiWidth()-16,Math.min(310,longest+12));if(w<70)return;
        var lines=mc.font.split(net.minecraft.network.chat.Component.literal(String.join("\n",content)),w-12);
        g.fill(8,8,8+w,18+lines.size()*10,0xED111D2C);
        for(int i=0;i<lines.size();i++)g.text(mc.font,lines.get(i),14,13+i*10,0xFF72DDC3);
    }
}
