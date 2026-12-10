package dev.cloudflight.mixin;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value=BlockItem.class,remap=false)
public interface NativePrinterBlockItemAccessor {
    @Invoker("getPlacementState")
    BlockState flightConsole$placementState(BlockPlaceContext context);
}
