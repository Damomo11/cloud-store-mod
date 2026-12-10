package dev.cloudflight.building;
public final class GhastBuilder {
    public static boolean running;
    public static boolean active(){return running;}
    public static net.minecraft.core.BlockPos position;
    public static GhastWorkMaterials.Requirement requirement;
    public static boolean waiting;
    public static boolean waitingForMaterialSwitch(net.minecraft.world.level.block.state.BlockState actual,net.minecraft.world.item.Item[] items){return waiting;}
    public static void observeWorkItems(net.minecraft.core.BlockPos pos,net.minecraft.world.level.block.state.BlockState actual,net.minecraft.world.item.Item[] items){position=pos;requirement=GhastWorkMaterials.observe(actual,items);}
}
