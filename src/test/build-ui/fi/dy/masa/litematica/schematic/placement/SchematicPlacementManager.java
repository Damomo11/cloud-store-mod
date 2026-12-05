package fi.dy.masa.litematica.schematic.placement;
import java.util.*;
public final class SchematicPlacementManager {
 public final List<SchematicPlacement> values=new ArrayList<>();private SchematicPlacement selected;
 public List<SchematicPlacement> getAllSchematicsPlacements(){return List.copyOf(values);}public SchematicPlacement getSelectedSchematicPlacement(){return selected;}public void setSelectedSchematicPlacement(SchematicPlacement value){selected=value;}
 public void addSchematicPlacement(SchematicPlacement value,boolean message){if(!values.contains(value))values.add(value);}public void removeSchematicPlacement(SchematicPlacement value){values.remove(value);if(selected==value)selected=null;}
}
