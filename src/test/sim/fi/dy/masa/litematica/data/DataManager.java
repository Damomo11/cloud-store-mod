package fi.dy.masa.litematica.data;

import dev.cloudflight.building.SimClient;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;

public final class DataManager {
    public static java.nio.file.Path getDefaultBaseSchematicDirectory(){return java.nio.file.Path.of(".");}
    public static SchematicPlacementManager getSchematicPlacementManager(){return SimClient.manager;}
}
