package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import java.util.*;

/** Reusable observation data is separate from current equipment and a new order's authoritative preview. */
public final class BuildCheckCache {
    static final List<String> MATERIAL_SCOPE_FIELDS=List.of("materialScope","materialZoneCount","materialScopeSummary","materialScopeZones","materialScopeTargets","materialScopeFallback","materialStartZone","legacyResumeLayer","zoneObserved");
    private BuildCheckCache(){}
    public static String sceneKey(BuildProjectData.Project p){
        String key=(p.type()==BuildProjectData.Type.MAP_ART?"map|":p.journal().isEmpty()?"":"deferred-v2|")+p.journal()+"|"+p.confirmed()+"|"+p.remaining();
        if(!p.placement().has("materialRules"))return key;
        var rules=new TreeMap<>(p.materialRules().asMap());
        return key+"|"+UUID.nameUUIDFromBytes(rules.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    public static boolean geometry(BuildProjectData.Project p,JsonObject check,String scope){
        return p!=null&&(!flag(check,"sceneInvalid")||selectionInterrupted(check))&&!sceneFailure(check)&&p.scope().equals(scope)&&p.sourceSha256().equals(HubCloudApi.text(check,"sourceSha256",""))
            &&scope.equals(HubCloudApi.text(check,"scope",""))&&check.has("materials")&&check.get("materials").isJsonObject()
            &&(flag(check,"scanComplete")||flag(check,"materialsComplete"))&&HubCloudApi.number(check,"unknown",1)==0&&HubCloudApi.number(check,"unknownCost",1)==0
            &&(check.has("sceneKey")?sceneKey(p).equals(HubCloudApi.text(check,"sceneKey","")):p.journals().isEmpty()||HubCloudApi.text(check,"at","").compareTo(p.updatedAt())>=0);
    }
    public static boolean fresh(JsonObject check){return !check.has("materialsFresh")||flag(check,"materialsFresh");}
    public static boolean stock(JsonObject check,String scope,String owner){return stock(check,scope,owner,BuildProjectData.ZonePolicy.DEFAULT);}
    public static boolean stock(JsonObject check,String scope,String owner,BuildProjectData.ZonePolicy policy){return matchesMaterialScope(check,policy)&&flag(check,"materialsComplete")&&fresh(check)&&scope.equals(HubCloudApi.text(check,"scope",""))&&owner.equals(HubCloudApi.text(check,"owner",""));}
    public static boolean matchesMaterialScope(JsonObject check,BuildProjectData.ZonePolicy policy){
        if(check.has("unverifiedZones")&&(!flag(check,"zoneObserved")
                ||HubCloudApi.text(check,"sceneKey","").startsWith("deferred|")))return false;
        String mode=HubCloudApi.text(check,"materialScope","all");
        boolean fallback=flag(check,"materialScopeFallback");
        return !flag(check,"materialRangeInvalid") && (!policy.scopedMaterials()||check.has("materialZoneCount")) && materialZoneCount(check)==policy.materialZoneCount()
            && (fallback?policy.materialByZones()&&mode.equals("all")&&!policy.buildByLayers():mode.equals(policy.materialMode()));
    }
    private static long materialZoneCount(JsonObject check){return check.has("materialZoneCount")?HubCloudApi.number(check,"materialZoneCount",-1):BuildProjectData.ZonePolicy.DEFAULT.materialZoneCount();}
    static boolean zonedMaterials(JsonObject check){return !HubCloudApi.text(check,"materialScope","all").equals("all");}
    static void invalidateMaterialRange(JsonObject check){
        check.addProperty("materialRangeInvalid",true);check.addProperty("materialsFresh",false);check.add("warehouseQuote",new JsonObject());
    }
    private static boolean flag(JsonObject value,String key){return value.has(key)&&value.get(key).isJsonPrimitive()&&value.get(key).getAsBoolean();}
    private static boolean selectionInterrupted(JsonObject check){
        return HubCloudApi.array(check,"rows").asList().stream().map(JsonElement::getAsJsonObject)
            .anyMatch(row->HubCloudApi.text(row,"name","").equals("检测中断")&&HubCloudApi.text(row,"detail","").equals("所选建筑已变化，请重新检测"));
    }
    private static boolean sceneFailure(JsonObject check){
        for(var item:HubCloudApi.array(check,"rows")){var row=item.getAsJsonObject();if(HubCloudApi.text(row,"state","").equals("未通过")&&Set.of("投影绑定","完整现场核算","投影状态恢复").contains(HubCloudApi.text(row,"name","")))return true;}return false;
    }
    public static boolean fatal(JsonObject check){
        if(flag(check,"cancelled"))return true;
        for(var item:HubCloudApi.array(check,"rows")){var row=item.getAsJsonObject();if(HubCloudApi.text(row,"state","").equals("未通过")&&Set.of("投影绑定","完整现场核算","投影状态恢复","检测中断").contains(HubCloudApi.text(row,"name","")))return true;}
        return false;
    }
    public static JsonObject preserve(JsonObject previous,JsonObject result){
        if(flag(result,"materialsComplete")||!flag(previous,"materialsComplete")&&!flag(previous,"scanComplete")||!HubCloudApi.text(previous,"sourceSha256","").equals(HubCloudApi.text(result,"sourceSha256",""))||!HubCloudApi.text(previous,"scope","").equals(HubCloudApi.text(result,"scope","")))return result;
        if(flag(previous,"materialRangeInvalid")||flag(result,"materialRangeInvalid")
                ||!HubCloudApi.text(previous,"materialScope","all").equals(HubCloudApi.text(result,"materialScope","all"))
                ||flag(previous,"materialScopeFallback")!=flag(result,"materialScopeFallback")||materialZoneCount(previous)!=materialZoneCount(result))return result;
        boolean sameOwner=HubCloudApi.text(previous,"owner","").equals(HubCloudApi.text(result,"owner",""));
        boolean newSiteEvidence=List.of("materials","materialStartZone","legacyResumeLayer").stream()
            .anyMatch(key->!Objects.equals(result.get(key),previous.get(key)));
        if(flag(result,"scanComplete")&&!sceneFailure(result)&&!flag(result,"cancelled")&&HubCloudApi.number(result,"unknown",1)==0&&HubCloudApi.number(result,"unknownCost",1)==0
                &&result.has("materials")&&newSiteEvidence){
            // New world evidence remains useful even when the subsequent warehouse query failed.
            result.add("warehouseQuote",new JsonObject());result.addProperty("materialsFresh",false);
            result.addProperty("refreshError",HubCloudApi.text(result,"summary","云仓查询未完成，已更新现场剩余需求"));return result;
        }
        boolean interruptedBeforeScan=!flag(result,"scanComplete")&&!result.has("materials");
        boolean invalidScene=sceneFailure(result)||HubCloudApi.number(result,"unknown",0)>0||HubCloudApi.number(result,"unknownCost",0)>0
            ||!interruptedBeforeScan&&!Objects.equals(result.get("materials"),previous.get("materials"));
        for(String key:List.of("materials","warehouseQuote","inventoryBaseline","materialsQueriedAt","scanAt","sceneKey","scanComplete","totalTargets","remaining","unknown","unknownCost","unsupportedSource","unverifiedZones")){
            if(!sameOwner&&Set.of("warehouseQuote","inventoryBaseline","materialsQueriedAt").contains(key)){result.remove(key);continue;}
            if(previous.has(key))result.add(key,previous.get(key).deepCopy());else result.remove(key);
        }
        for(String key:MATERIAL_SCOPE_FIELDS)if(previous.has(key))result.add(key,previous.get(key).deepCopy());else result.remove(key);
        if(!sameOwner)result.add("warehouseQuote",new JsonObject());
        result.addProperty("sceneInvalid",invalidScene);result.addProperty("materialsComplete",sameOwner&&flag(previous,"materialsComplete"));result.addProperty("materialsFresh",false);result.addProperty("refreshError",HubCloudApi.text(result,"summary","材料刷新未完成"));return result;
    }
}
