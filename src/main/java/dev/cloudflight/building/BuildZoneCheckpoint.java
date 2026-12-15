package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.building.BuildZoneGrid.ZoneId;
import dev.cloudflight.building.GhastProjectionPlan.ZonePass;
import java.util.*;

record BuildZoneCheckpoint(int layer,ZonePass pass,ZoneId active,Set<ZoneId> completed,Set<ZoneId> seams,
                           List<ZoneId> order,Set<ZoneId> retryDone,long verified,long unverified,Integer startLayer,boolean indexPending) {
    BuildZoneCheckpoint {
        completed=Set.copyOf(completed);seams=Set.copyOf(seams);order=List.copyOf(order);retryDone=Set.copyOf(retryDone);
    }
    record LegacyResume(BuildZoneCheckpoint checkpoint,GhastDeferredWork deferred) {}

    static LegacyResume migrateLegacy(GhastProjectionPlan plan,int layer,long remaining,GhastDeferredWork deferred,ZoneId near){
        if(!plan.zoned() || layer<=plan.minY() || plan.zonesAt(layer).isEmpty()
                || deferred.completedThrough()!=layer-1 || deferred.retrying())return null;
        long retained=0;
        for(var entry:deferred.entries()){
            int y=entry.pos().getY();
            if(y<plan.minY() || y>layer || plan.zoneTargets(y,ZoneId.of(entry.pos()))==0)return null;
            if(y<layer){
                if(!deferred.failed(entry.pos()))return null;
                retained++;
            }
        }
        long ahead=plan.targetsFrom(layer),total=plan.targetsFrom(plan.minY());
        if(remaining<retained || remaining-retained>ahead || total-ahead<retained)return null;
        var migrated=new BuildZoneCheckpoint(layer,ZonePass.WORK,null,Set.of(),Set.of(),
            BuildZoneGrid.orderForLayer(near,plan.zonesAt(layer)),Set.of(),total-ahead-retained,
            plan.unverifiedFrom(layer,Set.of()),null,false);
        migrated.validate(plan,deferred,total);
        return new LegacyResume(migrated,deferred);
    }

    static BuildZoneCheckpoint read(JsonObject checkpoint){
        if(!checkpoint.has("zoning"))return null;
        try{
            var json=checkpoint.getAsJsonObject("zoning");
            if(number(json,"size")!=BuildZoneGrid.SIZE)throw invalid("分区大小不是 64");
            var pass=ZonePass.valueOf(json.get("pass").getAsString());
            if(pass==ZonePass.ALL)throw invalid("未知施工轮次");
            var pending=json.get("indexPending");
            if(pending!=null && (!pending.isJsonPrimitive() || !pending.getAsJsonPrimitive().isBoolean()))throw invalid("索引状态无效");
            return new BuildZoneCheckpoint(Math.toIntExact(number(checkpoint,"layer")),pass,
                json.has("activeZone")?zone(json.get("activeZone")):null,zones(json,"completedZones"),zones(json,"seamZones"),
                List.copyOf(zones(json,"layerZoneOrder")),zones(json,"deferredRetryZonesDone"),number(json,"verifiedBlocks"),
                number(json,"unverifiedZoneCount"),json.has("startLayer")?Math.toIntExact(number(json,"startLayer")):null,pending!=null&&pending.getAsBoolean());
        }catch(IllegalStateException error){
            if(error.getMessage()!=null && error.getMessage().startsWith("分区续建存档"))throw error;
            throw invalid("字段格式错误",error);
        }catch(RuntimeException error){throw invalid("字段格式错误",error);}
    }
    private static long number(JsonObject json,String key){
        var value=json.getAsJsonPrimitive(key);
        if(!value.isNumber())throw invalid("不是整数："+key);
        return value.getAsBigDecimal().longValueExact();
    }
    private static ZoneId zone(JsonElement value){
        if(!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())throw invalid("区号格式错误");
        var parts=value.getAsString().split(",",-1);
        if(parts.length!=2)throw invalid("区号格式错误");
        var zone=new ZoneId(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]));
        if(!zone.key().equals(value.getAsString()))throw invalid("区号格式错误");
        return zone;
    }
    private static Set<ZoneId> zones(JsonObject json,String key){
        var zones=new LinkedHashSet<ZoneId>();
        for(var value:json.getAsJsonArray(key))if(!zones.add(zone(value)))throw invalid("区号重复："+key);
        return zones;
    }
    Map<String,Object> fields(){
        var fields=new LinkedHashMap<String,Object>();
        fields.put("size",BuildZoneGrid.SIZE);fields.put("pass",pass.name());
        if(active!=null)fields.put("activeZone",active.key());
        fields.put("completedZones",keys(completed));fields.put("seamZones",keys(seams));fields.put("layerZoneOrder",keys(order));
        fields.put("deferredRetryZonesDone",keys(retryDone));fields.put("verifiedBlocks",verified);fields.put("unverifiedZoneCount",unverified);
        if(startLayer!=null)fields.put("startLayer",startLayer);
        if(indexPending)fields.put("indexPending",true);
        return fields;
    }
    private static List<String> keys(Collection<ZoneId> zones){return zones.stream().map(ZoneId::key).toList();}
    int start(GhastProjectionPlan plan){return startLayer==null?plan.minY():startLayer;}
    void checkBounds(GhastProjectionPlan plan){
        if(!plan.zoned() || start(plan)<plan.minY() || layer<start(plan) || layer>plan.maxY())throw invalid("楼层超出投影范围");
        if(indexPending && (layer!=start(plan)||pass!=ZonePass.WORK||active!=null||!order.isEmpty()||!completed.isEmpty()
                ||!seams.isEmpty()||!retryDone.isEmpty()||verified!=0||unverified!=0))throw invalid("未建索引却包含已施工进度");
    }
    void checkOrder(GhastProjectionPlan plan){checkOrder(plan,plan.counts);}
    private void checkOrder(GhastProjectionPlan plan,BuildZoneIndex.Counts counts){
        checkBounds(plan);
        if(indexPending)return;
        var indexed=counts.zonesAt(layer);var ordered=new HashSet<>(order);
        if(!indexed.containsAll(completed)||!indexed.containsAll(seams)||!ordered.containsAll(retryDone)
                || active!=null&&!ordered.contains(active))throw invalid("区号不属于该轮投影");
        var pending=new HashSet<>(ordered);
        switch(pass){
            case WORK -> {
                if(!ordered.equals(indexed)||!Collections.disjoint(completed,seams)||!retryDone.isEmpty())throw invalid("普通施工区顺序不一致");
                pending.removeAll(completed);pending.removeAll(seams);
            }
            case SEAM -> {
                var covered=new HashSet<>(completed);covered.addAll(seams);
                if(seams.isEmpty()||!ordered.equals(seams)||!covered.equals(indexed)||!retryDone.isEmpty())throw invalid("接缝施工区顺序不一致");
                pending.removeAll(completed);
            }
            case RETRY -> {
                if(layer<=start(plan)||ordered.isEmpty()||!completed.equals(indexed)||!counts.zonesAt(layer-1).containsAll(ordered))throw invalid("补放区与上层进度不一致");
                pending.removeAll(retryDone);
            }
            default -> throw invalid("未知施工轮次");
        }
        if(active!=null&&!pending.contains(active))throw invalid("活动区已经完结");
        if(counts.unverifiedFrom(layer,completed)!=unverified)throw invalid("待核对区数不一致");
    }
    long validate(GhastProjectionPlan plan,GhastDeferredWork ledger,long total){
        return validate(plan,ledger,total,plan.counts);
    }
    long validate(GhastProjectionPlan plan,GhastDeferredWork ledger,long total,BuildZoneIndex.Counts counts){
        checkOrder(plan,counts);
        var indexed=counts.zonesAt(layer);
        int expectedFrontier=pass==ZonePass.RETRY?layer:layer==start(plan)?Integer.MIN_VALUE:layer-1;
        if(ledger.completedThrough()!=expectedFrontier && !(layer==plan.maxY() && completed.equals(indexed) && ledger.completedThrough()==layer))
            throw invalid("遗留账本楼层不一致");
        long expected=total-counts.targetsFrom(layer);
        for(var zone:completed)expected+=counts.zoneTargets(layer,zone);
        var retryZones=new HashSet<>(retryDone);if(pass==ZonePass.RETRY&&active!=null)retryZones.add(active);
        for(var entry:ledger.entries()){
            int height=entry.pos().getY();var zone=ZoneId.of(entry.pos());
            if(height<start(plan)||height>layer||counts.zoneTargets(height,zone)==0)throw invalid("遗留格不属于已施工范围");
            if(height<layer||completed.contains(zone)){
                if(entry.state().equals("route_pending"))throw invalid("已完结层区仍有原层待施工格");
                expected--;
            }
            if(entry.state().equals("retrying")){
                if(pass!=ZonePass.RETRY||height!=layer-1||retryDone.contains(zone))throw invalid("遗留账本补放轮次不一致");
                retryZones.add(zone);
            }
        }
        if(pass==ZonePass.RETRY&&!retryZones.equals(new HashSet<>(order)))throw invalid("补放区顺序与遗留账本不一致");
        long remaining=counts.unverifiedFrom(layer,completed);
        if(verified<0||verified!=expected)throw invalid("已确认格数与投影账本不一致");
        return remaining;
    }
    static IllegalStateException invalid(String detail){return invalid(detail,null);}
    private static IllegalStateException invalid(String detail,Throwable cause){
        return new IllegalStateException("分区续建存档无效 · "+detail+"，请核对原投影与施工记录",cause);
    }
}
