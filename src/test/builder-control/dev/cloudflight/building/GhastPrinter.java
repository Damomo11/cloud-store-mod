package dev.cloudflight.building;
/** Hardware boundary only; no printer, rendering or window is enabled. */
public final class GhastPrinter {
    public static boolean protocolRejected(net.minecraft.world.level.block.state.BlockState wanted,net.minecraft.world.level.block.state.BlockState actual){
        if(!actual.isAir())throw new AssertionError("Expected an unbuilt cell in the resume fixture");
        return false;
    }
    public static boolean requiresLook(net.minecraft.world.level.block.state.BlockState state){return state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock || state.getBlock() instanceof net.minecraft.world.level.block.BedBlock;}
    public void refreshProjection(){}
    public void refreshProjection(net.minecraft.core.BlockPos pos){}
    public int pauses,prints,displayedLayer=Integer.MIN_VALUE;
    public void pause(){pauses++;}
    public void print(){prints++;}
    public void layer(int y){pause();displayedLayer=y;}
}
