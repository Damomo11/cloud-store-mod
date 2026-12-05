package dev.cloudflight.building;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.*;
import java.util.*;
import net.minecraft.client.Minecraft;

/** Only the placement temporarily introduced for a read-only scan is owned by this lease. */
public final class BuildProjectionLease implements AutoCloseable {
    private final SchematicPlacementManager manager=DataManager.getSchematicPlacementManager();
    private final List<SchematicPlacement> before=List.copyOf(manager.getAllSchematicsPlacements());
    private final SchematicPlacement previous=manager.getSelectedSchematicPlacement();
    private final Object world=Minecraft.getInstance().level;
    private SchematicPlacement target;
    private List<SchematicPlacement> removed=List.of();
    private boolean temporary,closed;
    public void attached(SchematicPlacement placement){target=placement;temporary=!before.contains(target);removed=before.stream().filter(p->!manager.getAllSchematicsPlacements().contains(p)).toList();}
    @Override public void close(){
        if(closed||target==null)return;closed=true;
        boolean present=manager.getAllSchematicsPlacements().contains(target),ownsSelection=manager.getSelectedSchematicPlacement()==target;
        if(temporary&&present)manager.removeSchematicPlacement(target);
        if(Minecraft.getInstance().level!=world)return;
        // Removing the temporary projection manually also cancels restoration of its old placement.
        if(present)for(var original:removed)if(!manager.getAllSchematicsPlacements().contains(original))manager.addSchematicPlacement(original,false);
        if(ownsSelection&&(previous==null||manager.getAllSchematicsPlacements().contains(previous)))manager.setSelectedSchematicPlacement(previous);
    }
}
