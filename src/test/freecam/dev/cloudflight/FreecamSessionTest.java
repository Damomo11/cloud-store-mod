package dev.cloudflight;

import dev.cloudflight.freecam.*;
import dev.cloudflight.building.GhastBuilder;
import fi.dy.masa.tweakeroo.config.FeatureToggle;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.*;
import net.minecraft.client.player.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.*;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot;
import java.util.*;

/** Tests production session code, particularly the input/camera identity shared with a separate C toggle. */
public final class FreecamSessionTest {
    static final Minecraft MC=Minecraft.getInstance();
    static final FeatureToggle TWEAK=FeatureToggle.TWEAK_FREE_CAMERA;
    static int checks;
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static void near(double a,double b,String why){check(Math.abs(a-b)<1e-6,why+": "+a+" != "+b);}
    static void reset(String...mods)throws Exception{
        HubFreecam.returnBody();FabricLoader.getInstance().mods.clear();FabricLoader.getInstance().mods.addAll(List.of(mods));
        TWEAK.enabled=false;TWEAK.failNext=false;TWEAK.starts=0;fi.dy.masa.tweakeroo.util.CameraEntity.camera=null;com.souloutplus.camera.CameraState.camera=null;
        for(String name:List.of("previousLevel","previousConnection","previousPlayer")){var field=HubFreecam.class.getDeclaredField(name);field.setAccessible(true);field.set(null,null);}
        for(String name:List.of("failure","lastState")){var field=HubFreecam.class.getDeclaredField(name);field.setAccessible(true);field.set(null,"");}
        var list=HubFreecam.class.getDeclaredField("bridges");list.setAccessible(true);((List<?>)list.get(null)).clear();
        var installed=HubFreecam.class.getDeclaredField("installed");installed.setAccessible(true);installed.setBoolean(null,false);
        ClientTickEvents.START_CLIENT_TICK.listeners.clear();FlightClient.instance().flight=false;FlightClient.instance().repair=false;GhastBuilder.running=false;
        MC.player=new LocalPlayer();MC.level=new ClientLevel();MC.gameMode=new Object();MC.options=new Minecraft.Options();MC.smartCull=true;MC.screen=null;MC.hitResult=null;MC.setCameraEntity(MC.player);
        HubFreecam.install();ClientTickEvents.START_CLIENT_TICK.fire();
    }
    static BlockHitResult hit(double distance){return new BlockHitResult(MC.player.getEyePosition().add(distance,0,0),Direction.UP,new BlockPos((int)Math.floor(distance),1,0),false);}
    static void limits(){
        check(FreecamLimits.within(0,0,0,6.5,0,0,6.5),"equipment range boundary included");
        check(!FreecamLimits.within(0,0,0,6.501,0,0,6.5),"boundary cannot expand");
        check(!FreecamLimits.within(0,0,0,Double.NaN,0,0,6.5),"NaN target denied");
        check(!FreecamLimits.within(0,0,0,1,0,0,Double.POSITIVE_INFINITY),"invalid reach denied");
        check(!FreecamLimits.within(0,0,0,0,0,0,-1),"negative reach denied");
        near(FreecamLimits.rayLength(1000,6.5,8),160,"ray bounded by rendered world");
        near(FreecamLimits.rayLength(10,6.5,8),17.5,"ray can reach body from soul");
        for(boolean fast:List.of(false,true)){
            var d=FreecamLimits.movement(35,-20,1,1,1,fast);near(Math.sqrt(d[0]*d[0]+d[1]*d[1]+d[2]*d[2]),fast?1.05:.35,"diagonal has no extra speed");
        }
        var d=FreecamLimits.movement(90,0,1,0,0,false);near(d[0],-.35,"movement follows camera yaw");near(d[2],0,"yaw axis");
        d=FreecamLimits.movement(0,-90,1,0,0,false);near(d[1],.35,"movement follows pitch");
    }
    static void builtin()throws Exception{
        reset();var body=MC.player;var input=body.input;var position=body.position();
        HubFreecam.toggle();var camera=MC.getCameraEntity();check(HubFreecam.active()&&HubFreecam.ownsCamera(),"built-in active");
        check(camera!=body&&body.input!=input,"separate camera suppresses body movement");near(camera.getEyePosition().distanceTo(body.getEyePosition()),0,"no eye jump on entry");
        check(!MC.smartCull&&MC.options.getCameraType()==CameraType.FIRST_PERSON,"free camera rendering enabled");
        check(HubFreecam.turn(body,120,20),"mouse routed to soul");near(body.getYRot(),0,"mouse leaves body yaw");near(camera.getYRot(),18,"soul yaw follows mouse");
        MC.options.keyUp.down=true;ClientTickEvents.START_CLIENT_TICK.fire();check(camera.position().distanceTo(position)>.1,"camera moves");check(body.position().equals(position),"body never moves with soul");
        MC.screen=new Object();var stopped=camera.position();ClientTickEvents.START_CLIENT_TICK.fire();check(stopped.equals(camera.position()),"inventory pauses camera motion");MC.screen=null;
        camera.setPos(100,50,100);MC.hitResult=hit(6.5);check(HubFreecam.focused(),"near body target allowed from distant camera");
        check(HubFreecam.allowed(((BlockHitResult)MC.hitResult).getBlockPos()),"mining exact focused block allowed");check(!HubFreecam.allowed(new BlockPos(99,1,0)),"other mining target denied");
        MC.hitResult=hit(6.51);check(!HubFreecam.focused(),"camera proximity cannot add body reach");
        body.range=4.5;MC.hitResult=hit(5);check(!HubFreecam.focused(),"range is current server attribute");body.range=6.5;
        MC.hitResult=hit(2);MC.level.loaded=false;check(!HubFreecam.focused(),"unloaded target denied");MC.level.loaded=true;
        MC.level.result=hit(3);HubFreecam.pick(1);check(MC.hitResult==MC.level.result&&MC.crosshairPickEntity==null,"ray selects blocks, not entities");
        check(MC.level.lastRay.from().equals(camera.getEyePosition()),"ray originates at soul");check(MC.level.lastRay.player()==body,"clip context uses body");
        HubFreecam.toggle();check(!HubFreecam.active()&&MC.getCameraEntity()==body,"toggle returns to same body");check(body.input==input,"original keyboard input restored");
        check(MC.smartCull&&MC.options.getCameraType()==CameraType.THIRD_PERSON_BACK,"original camera preferences restored");HubFreecam.returnBody();check(body.input==input,"repeat cleanup safe");
    }
    static void lifecycle()throws Exception{
        reset();var old=MC.player;var oldInput=old.input;HubFreecam.toggle();MC.player=null;MC.level=null;MC.setCameraEntity(null);ClientTickEvents.START_CLIENT_TICK.fire();
        check(old.input==oldInput&&!HubFreecam.active(),"disconnect restores abandoned body's input");check(MC.smartCull&&MC.options.getCameraType()==CameraType.THIRD_PERSON_BACK,"disconnect restores rendering even if camera removed");
        reset();old=MC.player;oldInput=old.input;HubFreecam.toggle();MC.player=new LocalPlayer();var newInput=MC.player.input;MC.level=new ClientLevel();MC.setCameraEntity(MC.player);ClientTickEvents.START_CLIENT_TICK.fire();
        check(old.input==oldInput&&MC.player.input==newInput&&!HubFreecam.active(),"world/player replacement never overwrites new input");
        reset();oldInput=MC.player.input;HubFreecam.toggle();var foreign=new Entity();MC.setCameraEntity(foreign);ClientTickEvents.START_CLIENT_TICK.fire();check(MC.player.input==oldInput&&MC.getCameraEntity()==foreign,"camera takeover releases input without overwriting other mod");
        reset();HubFreecam.toggle();MC.player.health=19;ClientTickEvents.START_CLIENT_TICK.fire();check(!HubFreecam.active(),"injury returns to body");
        reset();HubFreecam.toggle();MC.player.alive=false;ClientTickEvents.START_CLIENT_TICK.fire();check(!HubFreecam.active(),"death returns to body");
        reset();FlightClient.instance().flight=true;try{HubFreecam.toggle();throw new AssertionError("auto task allowed manual entry");}catch(IllegalStateException expected){}check(!HubFreecam.active(),"auto flight denies manual entry");
        reset();HubFreecam.toggle();GhastBuilder.running=true;ClientTickEvents.START_CLIENT_TICK.fire();check(!HubFreecam.active(),"automation returns camera to body");
    }
    static void facing()throws Exception{
        reset();var body=MC.player;body.setYRot(10);body.setXRot(5);HubFreecam.toggle();MC.getCameraEntity().setYRot(95);MC.getCameraEntity().setXRot(20);
        String result=HubFreecam.withView(()->{near(body.getYRot(),95,"vanilla placement sees camera yaw");near(body.getXRot(),20,"vanilla placement sees camera pitch");check(body.connection.packets.size()==1,"look sent before vanilla use");return "placed";});
        check(result.equals("placed"),"placement result preserved");near(body.getYRot(),10,"placement restores body yaw");near(body.getXRot(),5,"placement restores body pitch");
        check(body.connection.packets.size()==2,"only look packets, no position/sneak/dismount packets");near(((Rot)body.connection.packets.get(0)).yaw(),95,"server receives placement facing");near(((Rot)body.connection.packets.get(1)).yaw(),10,"server receives original facing");
        var failure=new IllegalStateException("placement failed");try{HubFreecam.withView(()->{body.connection.fail=true;throw failure;});throw new AssertionError("error swallowed");}catch(IllegalStateException expected){check(expected==failure,"preserve original placement failure");check(expected.getSuppressed().length==1,"retain restore packet failure");}
        near(body.getYRot(),10,"local facing restored on failure");body.connection.fail=false;
    }
    static void shared()throws Exception{
        reset("tweakeroo");check(HubFreecam.externalInstalled(),"existing C owner detected");
        TWEAK.setBooleanValue(true);var same=MC.getCameraEntity();check(HubFreecam.active()&&HubFreecam.managed()&&!HubFreecam.ownsCamera(),"C camera adopted, no second camera");
        MC.hitResult=hit(3);check(HubFreecam.tweakerooInputs(),"reachable block can bypass tweak's input guard");MC.hitResult=hit(8);check(!HubFreecam.tweakerooInputs(),"guard retained outside body reach");
        HubFreecam.toggle();check(!TWEAK.enabled&&!HubFreecam.active()&&TWEAK.starts==1,"Hub exits same C session");
        HubFreecam.toggle();check(TWEAK.enabled&&MC.getCameraEntity()!=same&&TWEAK.starts==2,"Hub starts exactly one external session");
        TWEAK.setBooleanValue(false);check(!HubFreecam.active(),"C exit reflected by Hub immediately");
        TWEAK.enabled=true;fi.dy.masa.tweakeroo.util.CameraEntity.camera=null;HubFreecam.toggle();check(HubFreecam.active()&&TWEAK.starts==3,"stale enabled flag reset before entry");HubFreecam.returnBody();
        TWEAK.failNext=true;try{HubFreecam.toggle();throw new AssertionError("external failure swallowed");}catch(IllegalStateException expected){check(expected.getMessage().contains("test toggle failed"),"external failure actionable");}
        HubFreecam.toggle();check(HubFreecam.active(),"transient mod toggle failure can retry");
        MC.setCameraEntity(new Entity());check(!HubFreecam.active(),"enabled flag alone is not active camera");HubFreecam.returnBody();check(!TWEAK.enabled,"explicit return clears stale external flag");
        reset("souloutplus");com.souloutplus.camera.CameraState.toggle();check(HubFreecam.active()&&!HubFreecam.managed(),"real SouloutPlus retains its camera/action implementation");HubFreecam.toggle();check(!com.souloutplus.camera.CameraState.isSoulOut(),"Hub returns SouloutPlus camera");
        HubFreecam.toggle();check(com.souloutplus.camera.CameraState.isSoulOut(),"Hub starts same SouloutPlus session");HubFreecam.returnBody();
    }
    public static void main(String[] args)throws Exception{limits();builtin();lifecycle();facing();shared();System.out.println("FreecamSessionTest: "+checks+" checks passed");}
}
