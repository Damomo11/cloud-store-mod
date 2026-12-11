package dev.cloudflight.building;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.*;

/** A bucket uses the player's actual view ray. Only use it when vanilla will hit this exact cell. */
final class GhastWaterlogging {
    static GhastNativePlacement.Click click(LocalPlayer player,Vec3 eye,BlockPos pos,BlockState actual,Item item){
        var world=player.level();boolean fill=item==Items.WATER_BUCKET;
        if(fill && (!(actual.getBlock() instanceof LiquidBlockContainer container)
                    || !container.canPlaceLiquid(player,world,pos,actual,Fluids.WATER)
                    || world.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES,pos))
                || !fill && !(actual.getBlock() instanceof BucketPickup))return null;
        var fluid=fill?ClipContext.Fluid.NONE:ClipContext.Fluid.SOURCE_ONLY;
        for(var box:actual.getShape(world,pos).toAabbs()){
            var aim=box.move(pos).getCenter().subtract(eye);
            float yaw=(float)Math.toDegrees(Math.atan2(-aim.x,aim.z)),pitch=(float)-Math.toDegrees(Math.atan2(aim.y,aim.horizontalDistance()));
            var end=eye.add(Vec3.directionFromRotation(pitch,yaw).scale(player.blockInteractionRange()));
            var hit=world.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,fluid,player));
            if(hit.getType()==HitResult.Type.BLOCK && pos.equals(hit.getBlockPos()))return new GhastNativePlacement.Click(hit,yaw,pitch);
        }
        return null;
    }
}
