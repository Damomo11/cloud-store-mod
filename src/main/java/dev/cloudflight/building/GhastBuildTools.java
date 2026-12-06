package dev.cloudflight.building;

import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** Additional supplies for the printer's ordinary block interactions. */
public final class GhastBuildTools {
    private GhastBuildTools() {}
    public static boolean wantsIgnition(BlockState wanted){
        return wanted.getBlock() instanceof AbstractCandleBlock && wanted.getValue(AbstractCandleBlock.LIT);
    }
    public static boolean ignitionRequired(BlockState wanted,BlockState actual){
        return wantsIgnition(wanted) && actual.is(wanted.getBlock()) && !actual.getValue(AbstractCandleBlock.LIT)
            && (!(wanted.getBlock() instanceof CandleBlock) || wanted.getValue(CandleBlock.CANDLES).equals(actual.getValue(CandleBlock.CANDLES)));
    }
    public static boolean trapdoorRebuild(BlockState wanted,BlockState actual){
        return wanted.getBlock() instanceof TrapDoorBlock && actual.is(wanted.getBlock())
            && (wanted.getValue(TrapDoorBlock.FACING)!=actual.getValue(TrapDoorBlock.FACING)
                || wanted.getValue(TrapDoorBlock.HALF)!=actual.getValue(TrapDoorBlock.HALF));
    }
}
