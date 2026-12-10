package dev.cloudflight.building;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Allow only stationary, bound-mount projection corrections clear of both bodies. */
public final class GhastMiningGuard {
    private GhastMiningGuard() {}
    static String protectionAt(LevelReader world,BlockPos pos,BlockState actual){
        if(actual.hasBlockEntity() || world.getBlockEntity(pos)!=null)return "现有位置包含容器或方块实体，禁止自动拆除，请人工确认";
        if(!actual.canBeReplaced() && world instanceof Level level && !level.getEntitiesOfClass(ItemFrame.class,new AABB(pos).inflate(1),
            frame->pos.equals(frame.getPos().relative(frame.getDirection().getOpposite()))).isEmpty())return "此方块支撑展示框，禁止自动拆除，请人工确认";
        return null;
    }
    public static boolean safe(BlockPos target) {
        if(!GhastBuilder.stationaryPrinting() || !GhastBuilder.permits() || !GhastBuilder.contains(target))return false;
        var mc=Minecraft.getInstance();var player=mc.player;
        if(player==null || mc.level==null || !mc.level.hasChunkAt(target))return false;
        var actual=mc.level.getBlockState(target);
        if(protectionAt(mc.level,target,actual)!=null)return false;
        var equipment=GhastEquipment.read(player);
        if(!equipment.harness() || !equipment.chest() || (!equipment.driver() && !GhastBuilder.onBack()))return false;
        HappyGhast ghast=player.getVehicle() instanceof HappyGhast mounted?mounted:null;
        if(ghast==null)for(var candidate:mc.level.getEntitiesOfClass(HappyGhast.class,player.getBoundingBox().inflate(3)))
            if(candidate.getUUID().equals(equipment.mount())){ghast=candidate;break;}
        if(ghast==null || ghast.getDeltaMovement().lengthSqr()>.0025)return false;
        var block=new AABB(target);
        if(ghast.getBoundingBox().inflate(.05).intersects(block) || player.getBoundingBox().move(0,-.06,0).intersects(block))return false;
        var projected=GhastBuilder.projectionWorld();
        return projected!=null && GhastProjectionPlan.requiresRepair(projected.getBlockState(target),actual);
    }
}
