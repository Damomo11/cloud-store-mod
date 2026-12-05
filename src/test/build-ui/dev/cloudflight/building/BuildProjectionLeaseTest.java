package dev.cloudflight.building;
import fi.dy.masa.litematica.data.DataManager;import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;import net.minecraft.client.Minecraft;
public final class BuildProjectionLeaseTest {
 static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
 public static void run(){
  var manager=DataManager.getSchematicPlacementManager();
  for(String scenario:new String[]{"existing","temporary","replacement","manual-clear","manual-select","world-change"}){
   manager.values.clear();manager.setSelectedSchematicPlacement(null);var original=new SchematicPlacement();var other=new SchematicPlacement();var target=new SchematicPlacement();
   manager.addSchematicPlacement(other,false);manager.setSelectedSchematicPlacement(other);if(!scenario.equals("temporary"))manager.addSchematicPlacement(original,false);
   var lease=new BuildProjectionLease();if(scenario.equals("existing"))target=original;else{manager.removeSchematicPlacement(original);manager.addSchematicPlacement(target,false);}manager.setSelectedSchematicPlacement(target);lease.attached(target);
   var late=new SchematicPlacement();manager.addSchematicPlacement(late,false);
   if(scenario.equals("manual-clear"))manager.removeSchematicPlacement(target);if(scenario.equals("manual-select"))manager.setSelectedSchematicPlacement(late);if(scenario.equals("world-change"))Minecraft.getInstance().level=new Object();
   lease.close();check(manager.values.contains(other)&&manager.values.contains(late),"cleanup touched unrelated projections: "+scenario);
   check(manager.values.contains(target)==scenario.equals("existing"),"temporary projection retained or existing one lost: "+scenario);
   boolean restore=!scenario.equals("temporary")&&!scenario.equals("manual-clear")&&!scenario.equals("world-change");check(manager.values.contains(original)==restore,"old projection restored incorrectly: "+scenario);
   if(scenario.equals("manual-select"))check(manager.getSelectedSchematicPlacement()==late,"manual selection was overwritten");else if(!scenario.equals("world-change")&&!scenario.equals("manual-clear"))check(manager.getSelectedSchematicPlacement()==other,"previous selection not restored: "+scenario);
   manager.setSelectedSchematicPlacement(late);lease.close();check(manager.getSelectedSchematicPlacement()==late,"lease cleanup ran twice");
  }
  manager.values.clear();manager.setSelectedSchematicPlacement(null);
 }
}
