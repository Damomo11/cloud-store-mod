package fi.dy.masa.litematica.data;

import dev.cloudflight.building.SimClient;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;

public final class DataManager {
    public static SchematicPlacementManager getSchematicPlacementManager(){return SimClient.manager;}
}
