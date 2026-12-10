package dev.cloudflight.building;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cloudflight.compat.MinecraftCompat;
import java.lang.reflect.Field;
import java.util.Arrays;
import net.minecraft.client.*;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** Use the transformed keyPress shared with MaLiLib and Tweakeroo. No window, server or world. */
public final class BuildObserverInputTest {
    static Field field(Class<?> type,String name)throws Exception{
        for(Class<?> cls=type;cls!=null;cls=cls.getSuperclass())try{
            var f=cls.getDeclaredField(name);f.setAccessible(true);return f;
        }catch(NoSuchFieldException ignored){}
        throw new NoSuchFieldException(name);
    }
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var access=field(sun.misc.Unsafe.class,"theUnsafe");var memory=(sun.misc.Unsafe)access.get(null);
        var singleton=field(Minecraft.class,"instance");Object previous=singleton.get(null);
        var mc=(Minecraft)memory.allocateInstance(Minecraft.class);
        var player=(LocalPlayer)memory.allocateInstance(LocalPlayer.class);
        var mouse=(MouseHandler)memory.allocateInstance(MouseHandler.class);
        var window=(Window)memory.allocateInstance(Window.class);
        var keyboard=(KeyboardHandler)memory.allocateInstance(KeyboardHandler.class);
        var origin=new Vec3(-79018.6,112.1,-37769.5);
        field(LocalPlayer.class,"position").set(player,origin);
        field(Minecraft.class,"player").set(mc,player);field(Minecraft.class,"mouseHandler").set(mc,mouse);
        field(Minecraft.class,"window").set(mc,window);field(Window.class,"focused").setBoolean(window,true);
        field(MouseHandler.class,"minecraft").set(mouse,mc);field(MouseHandler.class,"mouseGrabbed").setBoolean(mouse,true);
        // Leave KeyboardHandler.minecraft unset: escaping our HEAD interception would enter vanilla or the other mod.
        var keyPress=KeyboardHandler.class.getDeclaredMethod("keyPress",long.class,int.class,KeyEvent.class);keyPress.setAccessible(true);
        var key=new KeyMapping("test.observer",MinecraftCompat.keyboard(),InputConstants.KEY_C,KeyMapping.Category.MISC);
        var c=new KeyEvent(InputConstants.KEY_C,0,0);var b=new KeyEvent(InputConstants.KEY_B,0,0);
        var worker=field(GhastBuilder.class,"instance");var oldWorker=worker.get(null);
        var running=field(GhastBuilder.class,"running");var binding=field(BuildInput.class,"observeKey");
        Object oldBinding=binding.get(null);boolean oldRunning=running.getBoolean(null);
        try{
            singleton.set(null,mc);running.setBoolean(null,true);binding.set(null,key);field(BuildInput.class,"owner").set(null,player);
            worker.set(null,memory.allocateInstance(GhastBuilder.class));
            keyPress.invoke(keyboard,0L,InputConstants.PRESS,b);check(GhastBuilder.pauseAfterBatch(),"B did not arm batch-end pause");
            keyPress.invoke(keyboard,0L,2,b);keyPress.invoke(keyboard,0L,InputConstants.RELEASE,b);
            check(GhastBuilder.pauseAfterBatch(),"B repeat or release cancelled pause");
            keyPress.invoke(keyboard,0L,InputConstants.PRESS,b);check(!GhastBuilder.pauseAfterBatch(),"second B did not cancel");
            BuildCamera.begin(0,0);
            keyPress.invoke(keyboard,0L,InputConstants.PRESS,c);check(BuildCamera.detached(),"C did not detach");
            keyPress.invoke(keyboard,0L,2,c);check(BuildCamera.detached(),"key repeat toggled twice");
            keyPress.invoke(keyboard,0L,InputConstants.RELEASE,c);
            var turn=Arrays.stream(MouseHandler.class.getDeclaredMethods()).filter(m->m.getName().endsWith("flightConsole$observerTurn")).findFirst().orElseThrow();
            turn.setAccessible(true);
            Operation<Void> bodyTurn=ignored->{throw new AssertionError("physical look reached the player's body");};
            turn.invoke(mouse,player,200d,1000d,bodyTurn);
            var view=BuildCamera.view(player,180,-30,.5f);
            check(Math.abs(view.yaw()-30)<.0001&&view.pitch()==90&&view.position().distanceToSqr(player.getEyePosition())<1e-12,"unexpected visual pose "+view+" at "+player.getEyePosition());
            check(player.getYRot()==0&&player.getXRot()==0&&player.position().equals(origin),"observer moved or turned the body");
            var diagonal=BuildCamera.step(BuildCamera.FORWARD|BuildCamera.LEFT,0);
            check(diagonal.y==0&&diagonal.x>0&&diagonal.z>0&&Math.abs(diagonal.length()-.65)<.0001,"camera movement or diagonal speed");
            keyPress.invoke(keyboard,0L,InputConstants.PRESS,c);check(!BuildCamera.detached(),"second C did not return to the body");
            running.setBoolean(null,false);keyPress.invoke(keyboard,0L,InputConstants.RELEASE,c);
            check(!BuildInput.key(InputConstants.PRESS,b),"B was captured outside construction");
            check(!BuildInput.key(InputConstants.PRESS,c),"C outside construction remained captured");
            running.setBoolean(null,true);key.setKey(MinecraftCompat.keyboard().getOrCreate(InputConstants.KEY_H));
            check(!BuildInput.observerInput(InputConstants.getKey(c),InputConstants.PRESS),"old binding toggled the camera");
            var h=new KeyEvent(InputConstants.KEY_H,0,0);keyPress.invoke(keyboard,0L,InputConstants.PRESS,h);
            check(BuildCamera.detached(),"rebound key did not detach");keyPress.invoke(keyboard,0L,InputConstants.RELEASE,h);
        }finally{
            BuildCamera.reset();field(BuildInput.class,"owner").set(null,null);field(BuildInput.class,"background").setBoolean(null,true);
            worker.set(null,oldWorker);binding.set(null,oldBinding);running.setBoolean(null,oldRunning);singleton.set(null,previous);
        }
        System.out.println("Passed transformed exclusive C press/repeat/release, key rebinding, visual-only look and return to body");
    }
}
