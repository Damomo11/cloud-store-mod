package dev.cloudflight.building;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.util.SchematicWorldRefresher;
import fi.dy.masa.malilib.util.LayerMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

public final class GhastPrinter {
    private final LayerMode mode=DataManager.getRenderLayerRange().getLayerMode();
    private final Direction.Axis axis=DataManager.getRenderLayerRange().getAxis();
    private final int single=DataManager.getRenderLayerRange().getLayerSingle();
    private final int below=DataManager.getRenderLayerRange().getLayerBelow();
    private final boolean follow=DataManager.getRenderLayerRange().shouldFollowPlayer();
    boolean enabled;
    public boolean usesEmt(){return false;}
    public boolean mining(){return false;}
    public void disableProtocol(){}
    public boolean continuous(){return GhastPlacement.clientAllowsV3();}
    public static boolean requiresLook(BlockState state){return state.getBlock() instanceof ChestBlock || state.hasProperty(BedBlock.PART) || state.getBlock() instanceof DoorBlock;}
    public static boolean protocolRejected(BlockState wanted,BlockState actual){return actual.is(wanted.getBlock()) && GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.REBUILD;}
    public void print(){enabled=true;}
    public void pause(){enabled=false;}
    public void layer(int height){
        pause();var range=DataManager.getRenderLayerRange();range.setAxis(Direction.Axis.Y);range.setLayerMode(LayerMode.ALL_BELOW);
        if(range.shouldFollowPlayer())range.toggleShouldFollowPlayer();range.setLayerBelow(height);
    }
    public void close(){
        pause();var range=DataManager.getRenderLayerRange();range.setAxis(axis);range.setLayerMode(mode);range.setLayerSingle(single);range.setLayerBelow(below);
        if(range.shouldFollowPlayer()!=follow)range.toggleShouldFollowPlayer();
    }
    public void refreshProjection(){SchematicWorldRefresher.INSTANCE.updateAll();}
    public void refreshProjection(BlockPos pos){SchematicWorldRefresher.INSTANCE.markSchematicChunkForRenderUpdate(pos);}
}
