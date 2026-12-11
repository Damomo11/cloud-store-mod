package dev.cloudflight.building;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.phys.AABB;

/** Allow only stationary, bound-mount projection corrections clear of both bodies. */
public final class GhastMiningGuard {
    private GhastMiningGuard() {}
    static String protectionAt(LevelReader world,BlockPos pos,BlockState actual){
        if(actual.hasBlockEntity() || world.getBlockEntity(pos)!=null)return "现有位置包含容器或方块实体，禁止自动拆除，请人工确认";
        if(actual.canBeReplaced())return null;
        for(var direction:Direction.values()){
            var neighbor=pos.relative(direction);
            if(!world.hasChunkAt(neighbor))return "邻格区块未加载，无法核对方块实体支撑，禁止自动拆除，请人工确认";
            var state=world.getBlockState(neighbor);
            if(!state.hasBlockEntity() && world.getBlockEntity(neighbor)==null)continue;
            if(!supported(new WithoutBlock(world,pos),neighbor,state) && supported(world,neighbor,state))
                return "此方块支撑现有告示牌、旗帜或方块实体（"+neighbor.toShortString()+"），禁止自动拆除，请人工确认";
        }
        if(world instanceof Level level && !level.getEntitiesOfClass(ItemFrame.class,new AABB(pos).inflate(1),
            frame->pos.equals(frame.getPos().relative(frame.getDirection().getOpposite()))).isEmpty())return "此方块支撑展示框，禁止自动拆除，请人工确认";
        return null;
    }
    private static boolean supported(LevelReader world,BlockPos pos,BlockState state){
        if(state.getBlock() instanceof WallHangingSignBlock sign)return sign.canPlace(state,world,pos);
        if(state.getBlock() instanceof BellBlock && state.getValue(BellBlock.ATTACHMENT)==BellAttachType.DOUBLE_WALL){
            var side=state.getValue(BellBlock.FACING);
            return FaceAttachedHorizontalDirectionalBlock.canAttach(world,pos,side) || FaceAttachedHorizontalDirectionalBlock.canAttach(world,pos,side.getOpposite());
        }
        if(state.getBlock() instanceof BrushableBlock)return !FallingBlock.isFree(world.getBlockState(pos.below()));
        return state.canSurvive(world,pos);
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
