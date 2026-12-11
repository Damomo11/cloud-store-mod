package dev.cloudflight.building;

import com.google.gson.JsonObject;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.world.WorldSchematic;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

final class GhastTargetWorld {
    GhastTargetWorld(Minecraft client,SchematicPlacement selected){}
    public WorldSchematic world(){return SimClient.projection;}
    public void prepare(BlockPos pos){}
    public void focusZone(BuildZoneGrid.ZoneId zone){SimClient.projectionWindow=Set.copyOf(BuildZoneGrid.contextChunks(zone));}
}

final class GhastPrinter {
    boolean enabled;
    public boolean usesEmt(){return false;}
    public boolean mining(){return false;}
    public void disableProtocol(){}
    public void print(){enabled=true;}
    public void pause(){enabled=false;}
    public void close(){pause();}
    public void layer(int height){pause();}
    public boolean continuous(){return GhastPlacement.clientAllowsV3();}
    public void refreshProjection(){}
    public void refreshProjection(BlockPos pos){}
    public static boolean requiresLook(BlockState state){return state.getBlock() instanceof ChestBlock || state.hasProperty(BedBlock.PART) || state.getBlock() instanceof DoorBlock;}
    public static boolean protocolRejected(BlockState wanted,BlockState state){return state.is(wanted.getBlock()) && GhastBlockInteraction.difference(wanted,state)==GhastBlockInteraction.Kind.REBUILD;}
}

record GhastEquipment(UUID mount,boolean driver,boolean onBack,boolean harness,boolean chest,String pose){
    public static GhastEquipment read(net.minecraft.client.player.LocalPlayer player){
        boolean riding=player.getVehicle()==SimClient.ghast;
        return new GhastEquipment(SimClient.ghast.getUUID(),riding,!riding && Math.abs(player.getY()-SimClient.ghast.getBoundingBox().maxY)<.08,true,true,riding?"driving":"on back");
    }
}

final class GhastBuildJournal {
    final Map<String,Integer> events=new HashMap<>();
    final List<Map<String,?>> zones=new ArrayList<>();
    record Receipt(long tick,int layer) {}
    final List<Receipt> zoneReceipts=new ArrayList<>();
    java.util.function.BiConsumer<String,Map<String,?>> observe=(type,data)->{};
    int deferredAtScan;
    Map<String,?> partial=Map.of(),lastDeferred=Map.of(),lastIntent=Map.of(),overflow=Map.of();
    String failure="",lastFault="";
    public String failure(){return failure;}
    public Path directory(){return Path.of(".");}
    public void event(String type,Map<String,?> data){
        events.merge(type,1,Integer::sum);
        if(type.equals("zone_completed") || type.equals("deferred_retry_started")){
            var row=new LinkedHashMap<String,Object>(data);row.put("tick",SimClient.time);zones.add(Map.copyOf(row));
        }
        if(type.equals("blocks_confirmed") && BuildSimEngine.active.scenario.equals("zone_layer")){
            var receipt=new Receipt(SimClient.time,((Number)data.get("layer")).intValue());
            for(var position:(List<?>)data.get("positions"))zoneReceipts.add(receipt);
        }
        if(type.equals("projection_scanned"))deferredAtScan=events.getOrDefault("placement_deferred",0);
        if(type.equals("place_intent"))lastIntent=Map.copyOf(data);
        if(type.equals("packet_trace_overflow"))overflow=Map.copyOf(data);
        if(type.equals("partial_delivery_closed"))partial=Map.copyOf(data);
        if(type.equals("placement_deferred"))lastDeferred=Map.copyOf(data);
        if(data.containsKey("faultLevel"))lastFault=type+": "+data;
        observe.accept(type,data);
        if(Boolean.getBoolean("sim.trace") && Set.of("failure","phase","batch_planned","cruise_degraded_to_stationary","placement_deferred","paused").contains(type))System.err.println(SimClient.time+" "+type+" "+data);
    }
    public JsonObject ledger(GhastDeferredWork work){return work.header();}
    public void checkpoint(Map<String,?> state,List<Map<String,Object>> inventory){}
    public void flush(){}
    public void close(){}
}

final class BuildProjects {
    // External material preparation is exercised by the material-work and real coordinator fixtures.
    public static boolean materialOwnsRobot(){return false;}
    public static BuildProjectData.Project selected(){return null;}
    public static BuildProjectData.Project running(){return null;}
    public static String warning(){return "";}
    static List<String> blockers(boolean onBack){return List.of();}
    static void recordMaterials(GhastProjectionPlan plan){}
    static void requireCapacity(GhastProjectionPlan plan){}
    public static void checkpoint(Map<String,?> state,Path directory){}
    public static void interrupted(BuildFeedback.Stop stop){}
}

final class BuildAutoResume {
    public static void paused(String reason){}
    public static void finished(){}
    static void transientPause(String reason,long confirmed){}
}
