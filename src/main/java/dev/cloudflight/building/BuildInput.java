package dev.cloudflight.building;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.FlightClient;
import dev.cloudflight.compat.MinecraftCompat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;

/** Blocks physical game input while leaving the builder's ordinary API input intact. */
public final class BuildInput {
    private static KeyMapping resumeKey,backgroundKey,observeKey;
    private static net.minecraft.client.player.LocalPlayer owner;
    private static net.minecraft.client.multiplayer.ClientLevel world;
    private static InputConstants.Key observedPress;
    private static boolean installed,wasLocked;
    private static boolean background=true;
    private static Boolean savedFocusPause;
    private BuildInput() {}
    public static void install(){
        if(installed || !BuildProjects.supported())return;installed=true;BuildProjects.install();
        var category=KeyMapping.Category.register(Identifier.fromNamespaceAndPath("flight_console","building"));
        resumeKey=KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flight_console.build_resume",MinecraftCompat.keyboard(),InputConstants.KEY_F7,category));
        backgroundKey=KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flight_console.build_background",MinecraftCompat.keyboard(),InputConstants.KEY_F9,category));
        observeKey=KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flight_console.build_observe",MinecraftCompat.keyboard(),InputConstants.KEY_C,category));
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            boolean active=locked();
            if(active){if(savedFocusPause==null)savedFocusPause=mc.options.pauseOnLostFocus;mc.options.pauseOnLostFocus=false;}
            else if(savedFocusPause!=null){mc.options.pauseOnLostFocus=savedFocusPause;savedFocusPause=null;}
            if(active)enter(mc);
            if(background() && mc.mouseHandler.isMouseGrabbed())mc.mouseHandler.releaseMouse();
            if(active&&!background&&mc.isWindowActive()&&!mc.getWindow().isIconified()&&!mc.mouseHandler.isMouseGrabbed())capture(mc);
            if(active){
                if(!observing())BuildCamera.clearKeys();
                BuildCamera.tick(mc);
                GhastBuilder.drawGuidance(mc);
            }
            if(!active && wasLocked){
                BuildCamera.reset();owner=null;world=null;
                if(MinecraftCompat.screen(mc)!=null)mc.mouseHandler.releaseMouse();
                else if(mc.player!=null&&mc.isWindowActive()&&!mc.getWindow().isIconified())mc.mouseHandler.grabMouse();
                KeyMapping.releaseAll();mc.mouseHandler.setIgnoreFirstMove();
            }
            wasLocked=active;
            while(resumeKey.consumeClick())if(!active && MinecraftCompat.screen(mc)==null)resume();
            while(backgroundKey.consumeClick())if(active)toggleBackground();
            // Physical events own this scoped binding. Discard vanilla clicks accumulated outside a build.
            while(observeKey.consumeClick()){}
        });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("flight_console","build_controls"),(graphics,delta)->render(graphics));
    }
    public static boolean locked(){return dev.cloudflight.compat.PrinterCapabilities.buildingSupported() && Minecraft.getInstance().player!=null && GhastBuilder.active();}
    public static KeyMapping resumeKey(){return resumeKey;}
    public static KeyMapping observeKey(){return observeKey;}
    public static boolean canShare(KeyMapping mapping,KeyMapping other){
        if(observeKey==null||mapping!=observeKey)return false;
        var options=Minecraft.getInstance().options;
        return other!=backgroundKey&&other!=resumeKey&&other!=FlightClient.instance().stopKey()
            &&other!=options.keyUp&&other!=options.keyDown&&other!=options.keyLeft&&other!=options.keyRight&&other!=options.keyJump&&other!=options.keyShift;
    }
    public static String resumeLabel(){return resumeKey==null?"F7":resumeKey.getTranslatedKeyMessage().getString();}
    public static boolean background(){return background && locked();}
    public static String backgroundLabel(){return backgroundKey==null?"F9":backgroundKey.getTranslatedKeyMessage().getString();}
    public static String observeLabel(){return observeKey==null?"C":observeKey.getTranslatedKeyMessage().getString();}
    public static boolean observing(){
        var mc=Minecraft.getInstance();
        return locked()&&!background&&mc.isWindowActive()&&!mc.getWindow().isIconified()&&mc.mouseHandler.isMouseGrabbed()&&MinecraftCompat.screen(mc)==null;
    }
    private static void enter(Minecraft mc){
        if(mc.player==owner&&mc.level==world)return;
        owner=mc.player;world=mc.level;background=true;BuildCamera.begin(owner.getYRot(),owner.getXRot());
        KeyMapping.releaseAll();GhastBuilder.record("manual_input_locked",java.util.Map.of("exit","Esc","resume",resumeLabel(),"background",backgroundLabel(),"observe",observeLabel()));
        GhastBuilder.report("自动建造中，"+backgroundLabel()+" 随身环视，"+observeLabel()+" 出窍观察，Esc 暂停。");
    }
    private static void capture(Minecraft mc){
        if(mc.isWindowActive()&&!mc.getWindow().isIconified())mc.mouseHandler.grabMouse();
        mc.mouseHandler.setIgnoreFirstMove();
    }
    private static void toggleBackground(){
        var mc=Minecraft.getInstance();enter(mc);
        background=!background;BuildCamera.attach();
        if(background){if(savedFocusPause==null)savedFocusPause=mc.options.pauseOnLostFocus;mc.options.pauseOnLostFocus=false;mc.mouseHandler.releaseMouse();}
        else capture(mc);
        GhastBuilder.record("background_control",java.util.Map.of("enabled",background,"key",backgroundLabel()));
        GhastBuilder.report(background?"已释放鼠标，可切换到其他应用。":"随身环视已开启，移动鼠标转头，Esc 暂停。");
    }
    private static void toggleObserver(){
        var mc=Minecraft.getInstance();enter(mc);background=false;
        if(BuildCamera.detached())BuildCamera.attach();else BuildCamera.detach(mc.player.getEyePosition());
        capture(mc);
    }
    public static boolean observerInput(InputConstants.Key key,int action){
        if(key.equals(observedPress)){
            if(action==InputConstants.RELEASE){observedPress=null;return true;}
            if(action!=InputConstants.PRESS)return true;
            observedPress=null;
        }
        if(action!=InputConstants.PRESS||observeKey==null||!locked()||!MinecraftCompat.matches(observeKey,key))return false;
        observedPress=key;toggleObserver();return true;
    }
    public static boolean key(int action,KeyEvent event){
        if(action==InputConstants.PRESS&&event.key()==InputConstants.KEY_ESCAPE&&(BuildProjects.cancelStarting()||BuildAutoResume.cancelWaiting()))return true;
        if(event.key()==InputConstants.KEY_B && locked()){
            if(action==InputConstants.PRESS)GhastBuilder.togglePauseAfterBatch();
            return true;
        }
        if(action==InputConstants.PRESS && backgroundKey!=null && backgroundKey.matches(event) && locked()){toggleBackground();return true;}
        if(observerInput(InputConstants.getKey(event),action))return true;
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
        }else if(BuildCamera.detached()&&observing()){
            var options=Minecraft.getInstance().options;
            boolean down=action!=InputConstants.RELEASE;
            if(options.keyUp.matches(event))BuildCamera.key(BuildCamera.FORWARD,down);
            if(options.keyDown.matches(event))BuildCamera.key(BuildCamera.BACK,down);
            if(options.keyLeft.matches(event))BuildCamera.key(BuildCamera.LEFT,down);
            if(options.keyRight.matches(event))BuildCamera.key(BuildCamera.RIGHT,down);
            if(options.keyJump.matches(event))BuildCamera.key(BuildCamera.UP,down);
            if(options.keyShift.matches(event))BuildCamera.key(BuildCamera.DOWN,down);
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
        String hint=background?backgroundLabel()+" 随身环视 · "+observeLabel()+" 出窍":(BuildCamera.detached()?"出窍观察 · "+observeLabel()+" 回到本体":"随身环视 · "+observeLabel()+" 出窍")+" · "+backgroundLabel()+" 释放鼠标";
        var content=new java.util.ArrayList<String>();content.add(title);
        if(BuildAutoResume.waiting())content.add(BuildAutoResume.status());
        else if(GhastBuilder.logDirectory()!=null && project.journals().contains(GhastBuilder.logDirectory().toString()))content.addAll(GhastBuilder.progress());
        else content.add("当前 · "+project.status());
        if(locked())content.add(hint+(GhastBuilder.pauseAfterBatch()?" · B 取消批末暂停":" · B 本批后暂停")+" · Esc 暂停");
        int longest=content.stream().mapToInt(mc.font::width).max().orElse(0);
        int w=Math.min(g.guiWidth()-16,Math.min(310,longest+12));if(w<70)return;
        var lines=mc.font.split(net.minecraft.network.chat.Component.literal(String.join("\n",content)),w-12);
        g.fill(8,8,8+w,18+lines.size()*10,0xED111D2C);
        for(int i=0;i<lines.size();i++)g.text(mc.font,lines.get(i),14,13+i*10,0xFF72DDC3);
    }
}
