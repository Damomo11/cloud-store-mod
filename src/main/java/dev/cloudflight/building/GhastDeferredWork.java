package dev.cloudflight.building;

import com.google.gson.*;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;

/** Persistent one-upper-layer retry ledger, independent of route and connection lifetimes. */
public final class GhastDeferredWork {
    public record Entry(BlockPos pos,String wanted,String reason,String state){}
    private final Map<BlockPos,Entry> entries=new LinkedHashMap<>();
    private final Set<BlockPos> changed=new LinkedHashSet<>();
    int size(){return entries.size();}
    void clearChanges(){changed.clear();}
    Map<BlockPos,Entry> changes(boolean all){
        var result=new LinkedHashMap<BlockPos,Entry>();
        if(all)result.putAll(entries);else for(var p:changed)result.put(p,entries.get(p));
        changed.clear();return result;
    }
    private void put(Entry e){if(!e.equals(entries.put(e.pos(),e)))changed.add(e.pos());}
    private int completedThrough=Integer.MIN_VALUE;
    private double retryHeight=Double.NaN;
    private boolean legacyFrontier;
    public int completedThrough(){return completedThrough;}
    public void completed(int layer){completedThrough=Math.max(completedThrough,layer);}
    public double retryHeight(){return retryHeight;}
    public void retryHeight(double height){retryHeight=height;}
    boolean recorded(BlockPos pos){return entries.containsKey(pos);}
    public boolean excluded(BlockPos pos){var e=entries.get(pos);return e!=null && !e.state().equals("route_pending");}
    void keepOnLayer(BlockPos pos,String wanted){put(new Entry(pos.immutable(),wanted,"起点通道受阻，保留原层施工目标","route_pending"));}
    int resumeRouteLayer(Predicate<Entry> missing){
        int first=entries.values().stream().filter(e->e.state().equals("route_pending") && missing.test(e))
            .mapToInt(e->e.pos().getY()).min().orElse(Integer.MAX_VALUE);
        if(first<=completedThrough){
            completedThrough=first-1;retryHeight=Double.NaN;
            for(var e:entries())if(e.state().equals("retrying"))put(new Entry(e.pos(),e.wanted(),e.reason(),"waiting"));
        }
        return first;
    }
    public boolean failed(BlockPos pos){var e=entries.get(pos);return e!=null&&(e.state().equals("failed")||e.state().equals("unverified"));}
    public boolean retrying(){return entries.values().stream().anyMatch(e->e.state().equals("retrying"));}
    public List<Entry> entries(){return List.copyOf(entries.values());}
    public long failures(){return entries.values().stream().filter(e->failed(e.pos())).count();}
    /** 0.10.64 could advance whole layers without ever leaving the previous work height. */
    public int recoverFrontier(int layer,double height){
        boolean old=legacyFrontier;legacyFrontier=false;
        if(!old || layer==Integer.MIN_VALUE || !Double.isFinite(height) || height>=layer)return layer;
        int firstUnreached=(int)Math.floor(height);
        entries.keySet().stream().filter(p->p.getY()>=firstUnreached).toList().forEach(this::resolved);
        completedThrough=Math.min(completedThrough,firstUnreached-1);retryHeight=Double.NaN;
        return firstUnreached;
    }
    public void resolved(BlockPos pos){if(entries.remove(pos)!=null)changed.add(pos);}
    /** Recheck only this unfinished upper-layer round's old, incorrectly ray-gated fast placements. */
    public int reopenLegacySearchFailures(Predicate<Entry> eligible){
        if(!retrying()||completedThrough==Integer.MIN_VALUE)return 0;int count=0;
        for(var e:List.copyOf(entries.values()))if(e.state().equals("failed")&&e.pos().getY()==completedThrough-1
                &&e.reason().equals("固定高度未找到可达且可交互的位置")&&eligible.test(e)){
            put(new Entry(e.pos(),e.wanted(),"重新核对旧版快速打印可达性误判","retrying"));count++;
        }return count;
    }
    public void defer(BlockPos pos,String wanted,String reason,boolean retry){
        var previous=entries.get(pos);
        if(previous!=null && previous.state().equals("failed"))return;
        put(new Entry(pos.immutable(),wanted,reason,retry?"failed":"waiting"));
    }
    public Set<BlockPos> beginRetry(){
        return beginRetry(entry->true);
    }
    Set<BlockPos> beginRetry(int height){return beginRetry(entry->entry.pos().getY()==height);}
    boolean retryScheduled(BlockPos pos){var entry=entries.get(pos);return entry!=null && entry.state().equals("retrying");}
    void restartZonedFrontier(){
        completedThrough=Integer.MIN_VALUE;retryHeight=Double.NaN;
        for(var entry:entries())if(entry.state().equals("retrying"))put(new Entry(entry.pos(),entry.wanted(),entry.reason(),"waiting"));
    }
    private Set<BlockPos> beginRetry(Predicate<Entry> selected){
        var result=new LinkedHashSet<BlockPos>();
        for(var entry:List.copyOf(entries.values()))if(selected.test(entry) && (entry.state().equals("retrying")
                || entry.state().equals("waiting") && (long)entry.pos().getY()+1<=completedThrough)){
            put(new Entry(entry.pos(),entry.wanted(),entry.reason(),"retrying"));result.add(entry.pos());
        }
        return result;
    }
    public void finishRetry(){
        for(var entry:List.copyOf(entries.values()))if(entry.state().equals("retrying"))defer(entry.pos(),entry.wanted(),entry.reason()+" · 上一层完成后补放仍未确认",true);
        retryHeight=Double.NaN;
    }
    public void unverified(BlockPos p,String wanted,String reason){put(new Entry(p.immutable(),wanted,reason,"unverified"));}
    public void finishTop(){
        for(var entry:List.copyOf(entries.values()))if(!failed(entry.pos()))defer(entry.pos(),entry.wanted(),entry.reason()+" · 已到施工顶层，保留未放置记录",true);
    }
    JsonObject header(){
        var json=new JsonObject();json.addProperty("version",2);json.addProperty("completedThrough",completedThrough);
        if(Double.isFinite(retryHeight))json.addProperty("retryHeight",retryHeight);
        return json;
    }
    public JsonObject snapshot(){
        var json=header();var rows=new JsonArray();for(var e:entries.values()){
            var row=new JsonObject();row.addProperty("x",e.pos().getX());row.addProperty("y",e.pos().getY());row.addProperty("z",e.pos().getZ());
            row.addProperty("wanted",e.wanted());row.addProperty("reason",e.reason());row.addProperty("state",e.state());rows.add(row);
        }json.add("entries",rows);return json;
    }
    public static GhastDeferredWork read(JsonObject json){
        var result=new GhastDeferredWork();if(json==null)return result;
        result.restoreHeader(json);
        var rows=json.getAsJsonArray("entries");
        for(var value:rows)result.restore(value.getAsJsonObject());return result;
    }
    void restoreHeader(JsonObject json){
        int version=json.has("version")?json.get("version").getAsInt():1;
        if(version<1 || version>2)throw new IllegalArgumentException("遗留位置记录版本不兼容");
        legacyFrontier=version==1;
        completedThrough=json.get("completedThrough").getAsInt();
        if(json.has("retryHeight")){retryHeight=json.get("retryHeight").getAsDouble();if(!Double.isFinite(retryHeight))throw new IllegalArgumentException("补放高度无效");}
    }
    void restore(JsonObject row){var pos=new BlockPos(row.get("x").getAsInt(),row.get("y").getAsInt(),row.get("z").getAsInt());
            String state=row.get("state").getAsString(),wanted=row.get("wanted").getAsString(),reason=row.get("reason").getAsString();
            if(!Set.of("waiting","retrying","failed","unverified","route_pending").contains(state)||wanted.length()>4096||reason.length()>2048||entries.containsKey(pos))throw new IllegalArgumentException("遗留位置记录无效");
            entries.put(pos,new Entry(pos,wanted,reason,state));
    }
}
