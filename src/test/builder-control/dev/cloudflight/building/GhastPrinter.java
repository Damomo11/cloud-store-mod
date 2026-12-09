package dev.cloudflight.building;
/** Hardware boundary only; no printer, rendering or window is enabled. */
public final class GhastPrinter {
    public static boolean requiresLook(net.minecraft.world.level.block.state.BlockState state){return state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock || state.getBlock() instanceof net.minecraft.world.level.block.BedBlock;}
    public int pauses,prints;
    public void pause(){pauses++;}
    public void print(){prints++;}
    public void layer(int y){}
}
