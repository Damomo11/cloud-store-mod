package dev.cloudflight.building;
/** Hardware boundary only; no printer, rendering or window is enabled. */
public final class GhastPrinter {
    boolean enabled;
    public boolean usesEmt(){return false;}
    public boolean mining(){return false;}
    public void disableProtocol(){}
    public static boolean protocolRejected(net.minecraft.world.level.block.state.BlockState wanted,net.minecraft.world.level.block.state.BlockState actual){
        return actual.is(wanted.getBlock()) && GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.REBUILD;
    }
    public static boolean requiresLook(net.minecraft.world.level.block.state.BlockState state){return state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock || state.hasProperty(net.minecraft.world.level.block.BedBlock.PART) || state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock;}
    public void refreshProjection(){}
    public void refreshProjection(net.minecraft.core.BlockPos pos){}
    public int pauses,prints,displayedLayer=Integer.MIN_VALUE;
    public void pause(){enabled=false;pauses++;}
    public void print(){enabled=true;prints++;}
    public void layer(int y){pause();displayedLayer=y;}
}
