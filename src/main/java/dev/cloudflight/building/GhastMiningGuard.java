package dev.cloudflight.building;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.phys.AABB;

/** Allow only stationary, bound-mount projection corrections clear of both bodies. */
public final class GhastMiningGuard {
    private GhastMiningGuard() {}
    public static boolean safe(BlockPos target) {
        if(!GhastBuilder.stationaryPrinting() || !GhastBuilder.permits() || !GhastBuilder.contains(target))return false;
        var mc=Minecraft.getInstance();var player=mc.player;
        if(player==null || mc.level==null)return false;
        var equipment=GhastEquipment.read(player);
        if(!equipment.harness() || !equipment.chest() || (!equipment.driver() && !GhastBuilder.onBack()))return false;
        HappyGhast ghast=player.getVehicle() instanceof HappyGhast mounted?mounted:null;
        if(ghast==null)for(var candidate:mc.level.getEntitiesOfClass(HappyGhast.class,player.getBoundingBox().inflate(3)))
            if(candidate.getUUID().equals(equipment.mount())){ghast=candidate;break;}
        if(ghast==null || ghast.getDeltaMovement().lengthSqr()>.0025)return false;
        var block=new AABB(target);
        if(ghast.getBoundingBox().inflate(.05).intersects(block) || player.getBoundingBox().move(0,-.06,0).intersects(block))return false;
        var projected=GhastBuilder.projectionWorld();
        return projected!=null && GhastProjectionPlan.requiresRepair(projected.getBlockState(target),mc.level.getBlockState(target));
    }
}
