package dev.cloudflight.building;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.*;

/** Ordinary riding input with predictive stopping. No position or velocity packets are fabricated. */
public final class GhastFlight {
    private final Minecraft mc=Minecraft.getInstance();
    private int stable, age;
    private Vec3 goal;
    private Vec3 last;
    private int still;
    private double clearanceY=Double.NaN;
    public void release() {
        if(mc.player==null)return;
        mc.options.keyUp.setDown(false);mc.options.keyJump.setDown(false);mc.options.keyShift.setDown(false);
        mc.player.input.keyPresses=Input.EMPTY;
        mc.player.setShiftKeyDown(false);
        mc.player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
    }
    private void input(boolean forward,boolean shift) {
        mc.options.keyUp.setDown(forward);mc.options.keyShift.setDown(shift);
        var input=new Input(forward,false,false,false,false,shift,false);
        mc.player.input.keyPresses=input;mc.player.connection.send(new ServerboundPlayerInputPacket(input));
    }
    public void target(Vec3 point) { release();goal=point;age=stable=still=0;last=null;clearanceY=Double.NaN; }
    public boolean move(HappyGhast mount) {
        if(goal==null)return true;
        age++;
        Vec3 pos=mount.position(), velocity=mount.getDeltaMovement();
        Vec3 destination=goal;
        if(!Double.isNaN(clearanceY)) {
            if(pos.y<clearanceY-.25)destination=new Vec3(pos.x,clearanceY,pos.z);
            else if(Math.hypot(goal.x-pos.x,goal.z-pos.z)>.4)destination=new Vec3(goal.x,clearanceY,goal.z);
            else clearanceY=Double.NaN;
        }
        Vec3 delta=destination.subtract(pos);
        if(last!=null && pos.distanceToSqr(last)<.00003)still++;else still=0;
        last=pos;
        if(goal.distanceTo(pos)<.4 && velocity.length()<.035) {
            release();
            if(++stable>=5){goal=null;return true;}return false;
        }
        stable=0;
        if(age>1200 || still>120)throw new IllegalStateException("乐魂飞行工位停滞，目标 "+goal);
        double brake=10;
        Vec3 steer=delta.subtract(velocity.scale(brake));
        if(steer.length()<.28){release();return false;}
        float yaw=(float)Math.toDegrees(Math.atan2(-steer.x,steer.z));
        float pitch=(float)-Math.toDegrees(Math.atan2(steer.y,Math.max(.005,steer.horizontalDistance())));
        Vec3 direction=steer.normalize();
        AABB next=mount.getBoundingBox().move(direction.scale(Math.min(.7,delta.length()))).inflate(.06);
        if(!mc.level.hasChunksAt(net.minecraft.core.BlockPos.containing(next.minX,next.minY,next.minZ),net.minecraft.core.BlockPos.containing(next.maxX,next.maxY,next.maxZ)))
            {release();return false;}
        var riderNext=mc.player.getBoundingBox().move(direction.scale(Math.min(.7,delta.length()))).inflate(.04);
        if(!mc.level.noCollision(mount,next) || !mc.level.noCollision(mc.player,riderNext)) {
            release();
            // Clear a blocked horizontal passage by moving above the nearby roof, then re-approach.
            if(Math.abs(delta.x)+Math.abs(delta.z)>.8 && age<1000) {
                var up=mount.getBoundingBox().move(0,.6,0).inflate(.06);
                var riderUp=mc.player.getBoundingBox().move(0,.6,0).inflate(.04);
                if(mc.level.noCollision(mount,up) && mc.level.noCollision(mc.player,riderUp)){
                    clearanceY=Math.max(pos.y+1,Double.isNaN(clearanceY)?pos.y+1:clearanceY+.5);
                    GhastBuilder.record("flight_detour",Map.of("goal",goal.toString(),"clearanceY",clearanceY,"position",pos.toString()));
                    return false;
                }
            }
            GhastBuilder.record("flight_collision_stop",Map.of("goal",goal.toString(),"position",pos.toString(),
                "nextMountFree",mc.level.noCollision(mount,next),"nextPlayerFree",mc.level.noCollision(mc.player,riderNext),
                "mountBox",next.toString(),"playerBox",riderNext.toString(),"velocity",velocity.toString(),
                "mountBlockCollision",mc.level.getBlockCollisions(mount,next).iterator().hasNext(),
                "playerBlockCollision",mc.level.getBlockCollisions(mc.player,riderNext).iterator().hasNext(),
                "nearbyEntities",mc.level.getEntities(mount,next).toString()));
            throw new IllegalStateException("乐魂前方通道被方块遮挡");
        }
        mc.player.setYRot(yaw);mc.player.setXRot(Math.clamp(pitch,-89,89));
        float rotation=net.minecraft.util.Mth.wrapDegrees(yaw-mount.getYRot());
        input(Math.abs(rotation)<35 || Math.abs(pitch)>80,false);
        return false;
    }
    public void dismount() {
        input(false,true);
    }
    public void mount(HappyGhast ghast) {
        release();
        var hand=mc.player.getOffhandItem().isEmpty()?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND;
        mc.gameMode.interact(mc.player,ghast,new EntityHitResult(ghast),hand);
    }
    public Vec3 goal() { return goal; }
}
