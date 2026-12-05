package dev.cloudflight.freecam;

import dev.cloudflight.FlightClient;
import dev.cloudflight.compat.MinecraftCompat;
import dev.cloudflight.building.GhastBuilder;
import java.util.*;
import java.lang.reflect.Constructor;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.CameraType;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

/** One manual freecam session: existing mod state when available, otherwise a client-only camera. */
public final class HubFreecam {
    private static final Minecraft MC=Minecraft.getInstance();
    private static final List<FreecamBridge> bridges=new ArrayList<>();
    private static LocalPlayer body;
    private static RemotePlayer camera;
    private static ClientInput originalInput,dummyInput;
    private static Object connection;
    private static ClientLevel level;
    private static CameraType previousType;
    private static boolean previousCull;
    private static float health;
    private static boolean installed;
    private static ClientLevel previousLevel;
    private static Object previousConnection;
    private static LocalPlayer previousPlayer;
    private static String lastState="";
    private static String failure="";
    private static Constructor<?> rotation;
    private HubFreecam(){}
    public static boolean externalInstalled(){return FabricLoader.getInstance().isModLoaded("tweakeroo")||FabricLoader.getInstance().isModLoaded("souloutplus");}
    public static void install(){
        if(installed)return;installed=true;
        if(FabricLoader.getInstance().isModLoaded("tweakeroo"))bridges.add(new FreecamBridge("Tweakeroo"));
        if(FabricLoader.getInstance().isModLoaded("souloutplus"))bridges.add(new FreecamBridge("SouloutPlus"));
        ClientTickEvents.START_CLIENT_TICK.register(mc->tick());
    }
    private static FreecamBridge external(){for(var bridge:bridges)if(bridge.active(MC.getCameraEntity()))return bridge;return null;}
    public static boolean ownsCamera(){return camera!=null&&MC.player==body&&MC.level==level&&MC.getConnection()==connection&&MC.getCameraEntity()==camera;}
    public static boolean active(){return MC.player!=null&&MC.level!=null&&(ownsCamera()||external()!=null);}
    public static boolean managed(){var bridge=external();return ownsCamera()||MC.player!=null&&MC.level!=null&&bridge!=null&&bridge.name().equals("Tweakeroo");}
    public static boolean tweakerooInputs(){var bridge=external();return bridge!=null&&bridge.name().equals("Tweakeroo")&&focused();}
    public static boolean automated(){var app=FlightClient.instance();return app!=null&&(app.flying()||app.repairing()||GhastBuilder.active());}
    public static String provider(){var bridge=external();return bridge!=null?bridge.name():ownsCamera()?"内置":bridges.isEmpty()?"内置":bridges.getFirst().name();}
    public static String status(){
        if(!failure.isEmpty())return failure;
        for(var bridge:bridges)if(!bridge.failure().isEmpty())return bridge.failure();
        return (active()?"已出窍":"已回魂")+" · "+provider()+(MC.player==null?"":" · 本体 "+String.format(Locale.ROOT,"%.1f",MC.player.blockInteractionRange())+" 格");
    }
    public static void toggle(){
        install();failure="";
        if(active()){returnBody();if(active())throw new IllegalStateException(status());return;}
        if(MC.player==null||MC.level==null)throw new IllegalStateException("请先进入世界再灵魂出窍");
        if(automated())throw new IllegalStateException("请先暂停自动建造、飞行或修装备，再手动出窍");
        if(MC.getCameraEntity()!=MC.player)throw new IllegalStateException("其他模组正在控制视角，请先退出该相机");
        try{
            for(var bridge:bridges)if(bridge.enabled())bridge.toggle();
            if(!bridges.isEmpty())bridges.getFirst().toggle();else enter();
            if(!active())throw new IllegalStateException("出窍没有生效，请检查当前相机与模组设置");
        }catch(RuntimeException error){returnBody();failure="出窍未完成 · "+FlightClient.message(error);throw error;}
    }
    private static void enter(){
        body=MC.player;level=MC.level;connection=MC.getConnection();previousCull=MC.smartCull;previousType=MC.options.getCameraType();
        camera=new RemotePlayer(level,body.getGameProfile()){@Override public boolean isSpectator(){return true;}};
        camera.noPhysics=true;camera.setNoGravity(true);var eye=body.getEyePosition();camera.setPos(eye.x,eye.y-camera.getEyeHeight(),eye.z);
        camera.setYRot(body.getYRot());camera.setXRot(body.getXRot());snapshot();health=body.getHealth();
        originalInput=body.input;dummyInput=new ClientInput();body.input=dummyInput;
        MC.options.setCameraType(CameraType.FIRST_PERSON);MC.smartCull=false;MC.setCameraEntity(camera);
    }
    public static void returnBody(){
        var errors=new ArrayList<String>();
        for(int i=0;i<bridges.size()+1;i++){var bridge=external();if(bridge==null)break;try{bridge.toggle();}catch(RuntimeException error){errors.add(FlightClient.message(error));break;}}
        for(var bridge:bridges)if(bridge.enabled())try{bridge.toggle();}catch(RuntimeException error){errors.add(FlightClient.message(error));}
        try{release();}catch(RuntimeException error){errors.add(FlightClient.message(error));}
        if(!errors.isEmpty()){failure="回魂尚需确认 · "+String.join("；",errors);org.slf4j.LoggerFactory.getLogger("flight_console").error(failure);if(FlightClient.instance()!=null)FlightClient.instance().notifyUser(failure);}
    }
    private static void release(){
        try{
            if(body!=null&&body.input==dummyInput)body.input=originalInput;
            if(camera!=null){
                if(MC.getCameraEntity()==camera)MC.setCameraEntity(MC.player);
                MC.options.setCameraType(previousType);MC.smartCull=previousCull;
            }
        }finally{camera=null;body=null;level=null;connection=null;originalInput=dummyInput=null;}
    }
    private static void snapshot(){camera.xo=camera.getX();camera.yo=camera.getY();camera.zo=camera.getZ();camera.yRotO=camera.getYRot();camera.xRotO=camera.getXRot();}
    private static void tick(){
        try{
            if((previousLevel!=MC.level||previousConnection!=MC.getConnection()||previousPlayer!=MC.player)&&(previousLevel!=null||previousConnection!=null))returnBody();
            previousLevel=MC.level;previousConnection=MC.getConnection();previousPlayer=MC.player;
            String state=active()?"出窍 · "+provider():"回魂";
            if(!state.equals(lastState)){lastState=state;org.slf4j.LoggerFactory.getLogger("flight_console").info("Freecam state: {}",state);}
            if(camera!=null&&!body.isAlive()){returnBody();return;}
            if(active()&&automated()){returnBody();FlightClient.instance().notifyUser("自动任务运行中，已回魂；暂停后可手动出窍");return;}
            if(!ownsCamera()){if(camera!=null)release();return;}
            if(body.getHealth()<health){returnBody();FlightClient.instance().notifyUser("本体受伤，已自动回魂");return;}health=body.getHealth();
            snapshot();if(MinecraftCompat.screen(MC)!=null)return;
            var o=MC.options;double forward=(o.keyUp.isDown()?1:0)-(o.keyDown.isDown()?1:0),right=(o.keyRight.isDown()?1:0)-(o.keyLeft.isDown()?1:0),up=(o.keyJump.isDown()?1:0)-(o.keyShift.isDown()?1:0);
            var delta=FreecamLimits.movement(camera.getYRot(),camera.getXRot(),forward,right,up,o.keySprint.isDown());camera.setPos(camera.position().add(delta[0],delta[1],delta[2]));
        }catch(RuntimeException|LinkageError error){failure="灵魂出窍已停止 · "+FlightClient.message(error);org.slf4j.LoggerFactory.getLogger("flight_console").error(failure,error);returnBody();if(FlightClient.instance()!=null)FlightClient.instance().notifyUser(failure);}
    }
    public static boolean turn(Entity entity,double dx,double dy){if(ownsCamera()&&entity==body){camera.turn(dx,dy);return true;}return false;}
    public static void pick(float partial){
        if(!active())return;var view=MC.getCameraEntity();var from=view.getEyePosition(partial);var eye=MC.player.getEyePosition();
        double distance=FreecamLimits.rayLength(from.distanceTo(eye),MC.player.blockInteractionRange(),MC.options.renderDistance().get());
        MC.hitResult=MC.level.clip(new ClipContext(from,from.add(view.getViewVector(partial).scale(distance)),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,MC.player));MC.crosshairPickEntity=null;
    }
    public static boolean allowed(BlockHitResult hit){
        if(!active()||!failure.isEmpty()||automated()||MC.gameMode==null||MinecraftCompat.screen(MC)!=null||hit.getType()!=HitResult.Type.BLOCK||!MC.level.hasChunkAt(hit.getBlockPos()))return false;
        var eye=MC.player.getEyePosition();var point=hit.getLocation();return FreecamLimits.within(eye.x,eye.y,eye.z,point.x,point.y,point.z,MC.player.blockInteractionRange());
    }
    public static boolean focused(){return MC.hitResult instanceof BlockHitResult hit&&allowed(hit);}
    public static boolean allowed(BlockPos pos){
        if(MC.hitResult instanceof BlockHitResult hit&&hit.getBlockPos().equals(pos))return allowed(hit);
        return false;
    }
    public static void interactionFailed(RuntimeException error){failure="出窍交互已暂停，请回魂后重试 · "+FlightClient.message(error);org.slf4j.LoggerFactory.getLogger("flight_console").error(failure,error);if(FlightClient.instance()!=null)FlightClient.instance().notifyUser(failure);}
    public static <T> T withView(Supplier<T> action){
        if(!managed())return action.get();
        var player=MC.player;var view=MC.getCameraEntity();float yaw=player.getYRot(),pitch=player.getXRot();
        RuntimeException failed=null;
        try{player.setYRot(view.getYRot());player.setXRot(view.getXRot());sendLook();return action.get();}
        catch(RuntimeException error){failed=error;throw error;}
        finally{
            player.setYRot(yaw);player.setXRot(pitch);
            try{sendLook();}catch(RuntimeException error){if(failed!=null)failed.addSuppressed(error);else throw error;}
        }
    }
    private static void sendLook(){
        try{
            if(rotation==null)for(var constructor:ServerboundMovePlayerPacket.Rot.class.getConstructors())if(constructor.getParameterCount()==3||constructor.getParameterCount()==4){rotation=constructor;break;}
            if(rotation==null)throw new IllegalStateException("当前版本没有可用的朝向包");var p=MC.player;
            Object packet=rotation.getParameterCount()==4?rotation.newInstance(p.getYRot(),p.getXRot(),p.onGround(),p.horizontalCollision):rotation.newInstance(p.getYRot(),p.getXRot(),p.onGround());
            p.connection.send((Packet<?>)packet);
        }catch(ReflectiveOperationException error){throw new IllegalStateException("出窍放置朝向同步失败",error);}
    }
}
