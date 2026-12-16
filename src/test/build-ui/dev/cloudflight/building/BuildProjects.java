package dev.cloudflight.building;
import java.util.*;import com.google.gson.*;import java.nio.file.*;
public final class BuildProjects {
 public static String materialEditBlocker(String id){return GhastBuilder.active()?"请先暂停施工":"";}
 public static void changeMaterial(String id,String source,String target,JsonObject expected)throws Exception{
    if(!materialEditBlocker(id).isEmpty())throw new IllegalStateException(materialEditBlocker(id));
    store.materialRules(id,BuildMaterialRules.change(expected,source,target));
 }
 public static void setStartLayer(String id,Integer value)throws Exception{store.startLayer(id,value);}
 public static BuildProjectData.ZonePolicy zonePolicy(String id){return store.zonePolicy(id);}
 public static boolean canSetZonePolicy(String id){return !GhastBuilder.active();}
 public static void setZonePolicy(String id,BuildProjectData.ZonePolicy policy)throws Exception{if(!canSetZonePolicy(id))throw new IllegalStateException("请先暂停施工");store.setZonePolicy(id,policy);}
 public static boolean cancelStarting(){return false;}
 public static BuildProjectData store;public static String selected="";public static BuildStartCheck job;public static int starts,checks,refreshes,deletes,partialConfirmations;public static boolean current,checkFails,loaded,reusable;public static List<String> blocked=List.of();public static List<BuildMaterialPlan.Material> materials=List.of();public static JsonObject pending;
 public static String scope(){return store.get(selected).scope();}
 public static String suggestedMapOrigin(){return "0, 64, 0";}
 public static void setType(String id,BuildProjectData.Type type)throws Exception{store.type(id,type);}
 public static BuildProjectData.Project createMap(String name,Path file,int x,int y,int z,String rotation,String mirror)throws Exception{var p=create(name,null);store.type(p.id(),BuildProjectData.Type.MAP_ART);return store.get(p.id());}
 public static boolean compatible=true;
 public static boolean supported(){return compatible;}public static List<BuildProjectData.Project> list(){return selected.isEmpty()?List.of():List.of(store.get(selected));}public static BuildProjectData.Project selected(){return store.get(selected);}public static String warning(){return "";}public static void requestHistory(String id){}public static void requestHistory(String id,boolean force){}public static List<String> blockers(){return blocked;}
 public static List<fi.dy.masa.litematica.schematic.placement.SchematicPlacement> placements(){return List.of(new fi.dy.masa.litematica.schematic.placement.SchematicPlacement());}
 public static BuildProjectData.Project create(String name,fi.dy.masa.litematica.schematic.placement.SchematicPlacement placement)throws Exception{var p=store.create(name,"a".repeat(24)+"/"+java.util.UUID.randomUUID(),"minecraft:overworld","fixture",new JsonObject(),"b".repeat(64),"");selected=p.id();return p;}
 public static BuildWorkflow.Next workflow(){var p=selected();return BuildWorkflow.next(p==null?"":p.phase(),p!=null&&p.unresolvedOrder(),p==null?new JsonObject():store.check(selected),current,job!=null&&!job.done(),false,false,blocked);}
 public static boolean projectionLoaded(String id){return loaded;}public static void toggleProjection(String id){loaded=!loaded;}public static void shelve(String id)throws Exception{store.shelve(id);loaded=false;}public static String deleteBlocker(String id){return job!=null&&!job.done()?"工程正在检测，请先取消检测":store.get(id).unresolvedOrder()?"原取货单尚未结清":"";}
 public static void delete(String id)throws Exception{String reason=deleteBlocker(id);if(!reason.isEmpty())throw new IllegalStateException(reason);var p=store.get(id);store.delete(id);var next=store.selected(p.scope());selected=next==null?"":next.id();deletes++;}
 public static BuildStartCheck checking(){return job;}public static void beginCheck(){if(checkFails)throw new IllegalStateException("云仓正在核对");job=new BuildStartCheck(selected);checks++;}public static void cancelCheck(){job.cancel();}public static void resumeSelected(){starts++;}public static void select(String id){selected=id;}public static boolean materialBusy(){return false;}public static boolean materialPending(String id){return false;}public static List<BuildMaterialPlan.Material> materialRows(String id){return BuildCheckCache.matchesMaterialScope(store.check(id),zonePolicy(id))?materials:List.of();}public static BuildProjectData data(){return store;}public static long metric(JsonObject j,String key){return 0;}public static String diagnostics(){return "";}public static List<JsonObject> recent(String id){return List.of();}public static List<String> details(String id){return List.of();}public static String historyStatus(String id){return "";}public static void openLogDirectory(){}public static void exportSelected(){}
 public static void prepareCheck(){if(checkFails)throw new IllegalStateException("云仓正在核对");if(job!=null&&!job.done())return;job=new BuildStartCheck(selected);refreshes++;}
 public static void ensureMaterials(String id){if(!reusable)prepareCheck();}public static boolean materialInventoryReserved(String id){return false;}
 public static boolean syncStarting(String id){return false;}public static String syncStatus(){return "QQ 建筑已同步";}public static void synchronize(){}public static long totalActiveMillis(String id){return 0;}
 public static void resume(String id){starts++;}public static JsonObject pendingSupply(String id){return pending;}public static boolean canConfirmPartialSupply(String id){return pending!=null&&!pending.get("trackedRequest").getAsBoolean();}public static void confirmPartialSupply(String id,String request){checkRequest(request);partialConfirmations++;starts++;}private static void checkRequest(String request){if(pending==null||!pending.get("requestId").getAsString().equals(request))throw new IllegalStateException("原单变化");}
 public static boolean reusableCheck(String id){return reusable&&BuildCheckCache.matchesMaterialScope(store.check(id),zonePolicy(id));}public static String materialStatus(String id){return "没有合成任务";}public static void stopMaterialWork(){}public static void craftMaterials(String id,String item){}public static void acknowledgeMaterial(String id){}
 public static List<BuildStartCheck.Row> localChecks(String id){return List.of();}public static List<BuildStartCheck.Row> checkRows(String id){return job==null?List.of():job.rows();}public static void log(BuildProjectData.Project p,String type,String message,Map<String,?> fields){}
}
