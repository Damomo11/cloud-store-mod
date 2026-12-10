package dev.cloudflight.building;

import me.aleksilassila.litematica.printer.utils.InventoryUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.*;

/** A bucket uses the player's actual view ray. Only use it when vanilla will hit this exact cell. */
final class GhastWaterlogging {
    enum Result { BLOCKED, SWITCHING, SENT }
    static Result use(Minecraft mc,BlockPos pos,BlockState actual,Item item){
        var player=mc.player;var world=mc.level;boolean fill=item==Items.WATER_BUCKET;
        if(fill && (!(actual.getBlock() instanceof LiquidBlockContainer container)
                    || !container.canPlaceLiquid(player,world,pos,actual,Fluids.WATER)
                    || world.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES,pos))
                || !fill && !(actual.getBlock() instanceof BucketPickup))return Result.BLOCKED;
        float yaw=player.getYRot(),pitch=player.getXRot();
        try{
            if(!aimAtTarget(player,pos,actual,fill))return Result.BLOCKED;
            if(!player.getMainHandItem().is(item)){
                InventoryUtils.switchToItems(player,new Item[]{item});return Result.SWITCHING;
            }
            mc.gameMode.useItem(player,InteractionHand.MAIN_HAND);
            return Result.SENT;
        }finally{player.setYRot(yaw);player.setXRot(pitch);}
    }
    private static boolean aimAtTarget(net.minecraft.client.player.LocalPlayer player,BlockPos pos,BlockState actual,boolean fill){
        var fluid=fill?ClipContext.Fluid.NONE:ClipContext.Fluid.SOURCE_ONLY;
        var eye=player.getEyePosition();var world=player.level();
        for(var box:actual.getShape(world,pos).toAabbs()){
            var aim=box.move(pos).getCenter().subtract(eye);
            player.setYRot((float)Math.toDegrees(Math.atan2(-aim.x,aim.z)));
            player.setXRot((float)-Math.toDegrees(Math.atan2(aim.y,aim.horizontalDistance())));
            var end=eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
            var hit=world.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,fluid,player));
            if(hit.getType()==HitResult.Type.BLOCK && pos.equals(hit.getBlockPos()))return true;
        }
        return false;
    }
}
