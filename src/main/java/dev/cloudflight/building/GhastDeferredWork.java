package dev.cloudflight.building;

import com.google.gson.*;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;

/** Persistent one-upper-layer retry ledger, independent of route and connection lifetimes. */
public final class GhastDeferredWork {
    public record Entry(BlockPos pos,String wanted,String reason,String state){}
    private final Map<BlockPos,Entry> entries=new LinkedHashMap<>();
    private int completedThrough=Integer.MIN_VALUE;
    private double retryHeight=Double.NaN;
    private boolean legacyFrontier;
    public int completedThrough(){return completedThrough;}
    public void completed(int layer){completedThrough=Math.max(completedThrough,layer);}
    public double retryHeight(){return retryHeight;}
    public void retryHeight(double height){retryHeight=height;}
    public boolean excluded(BlockPos pos){return entries.containsKey(pos);}
    public boolean failed(BlockPos pos){var e=entries.get(pos);return e!=null&&e.state().equals("failed");}
    public boolean retrying(){return entries.values().stream().anyMatch(e->e.state().equals("retrying"));}
    public List<Entry> entries(){return List.copyOf(entries.values());}
    public long failures(){return entries.values().stream().filter(e->e.state().equals("failed")).count();}
    /** 0.10.64 could advance whole layers without ever leaving the previous work height. */
    public int recoverFrontier(int layer,double height){
        boolean old=legacyFrontier;legacyFrontier=false;
        if(!old || layer==Integer.MIN_VALUE || !Double.isFinite(height) || height>=layer)return layer;
        int firstUnreached=(int)Math.floor(height);
        entries.keySet().removeIf(p->p.getY()>=firstUnreached);
        completedThrough=Math.min(completedThrough,firstUnreached-1);retryHeight=Double.NaN;
        return firstUnreached;
    }
    public void resolved(BlockPos pos){entries.remove(pos);}
    /** Recheck only this unfinished upper-layer round's old, incorrectly ray-gated fast placements. */
    public int reopenLegacySearchFailures(Predicate<Entry> eligible){
        if(!retrying()||completedThrough==Integer.MIN_VALUE)return 0;int count=0;
        for(var e:List.copyOf(entries.values()))if(e.state().equals("failed")&&e.pos().getY()==completedThrough-1
                &&e.reason().equals("固定高度未找到可达且可交互的位置")&&eligible.test(e)){
            entries.put(e.pos(),new Entry(e.pos(),e.wanted(),"重新核对旧版快速打印可达性误判","retrying"));count++;
        }return count;
    }
    public void defer(BlockPos pos,String wanted,String reason,boolean retry){
        var previous=entries.get(pos);
        if(previous!=null && previous.state().equals("failed"))return;
        entries.put(pos.immutable(),new Entry(pos.immutable(),wanted,reason,retry?"failed":"waiting"));
    }
    public Set<BlockPos> beginRetry(){
        var result=new LinkedHashSet<BlockPos>();
        for(var e:List.copyOf(entries.values()))if(e.state().equals("retrying")
                || e.state().equals("waiting") && (long)e.pos().getY()+1<=completedThrough){
            entries.put(e.pos(),new Entry(e.pos(),e.wanted(),e.reason(),"retrying"));result.add(e.pos());
        }
        return result;
    }
    public void finishRetry(){
        for(var e:List.copyOf(entries.values()))if(e.state().equals("retrying"))defer(e.pos(),e.wanted(),"上一层完成后补放仍未确认",true);
        retryHeight=Double.NaN;
    }
    public void finishTop(){
        for(var e:List.copyOf(entries.values()))if(!e.state().equals("failed"))defer(e.pos(),e.wanted(),"已到施工顶层，保留未放置记录",true);
    }
    public JsonObject snapshot(){
        var json=new JsonObject();json.addProperty("version",2);json.addProperty("completedThrough",completedThrough);
        if(Double.isFinite(retryHeight))json.addProperty("retryHeight",retryHeight);
        var rows=new JsonArray();for(var e:entries.values()){
            var row=new JsonObject();row.addProperty("x",e.pos().getX());row.addProperty("y",e.pos().getY());row.addProperty("z",e.pos().getZ());
            row.addProperty("wanted",e.wanted());row.addProperty("reason",e.reason());row.addProperty("state",e.state());rows.add(row);
        }json.add("entries",rows);return json;
    }
    public static GhastDeferredWork read(JsonObject json){
        var result=new GhastDeferredWork();if(json==null)return result;
        int version=json.has("version")?json.get("version").getAsInt():1;
        if(version<1 || version>2)throw new IllegalArgumentException("遗留位置记录版本不兼容");
        result.legacyFrontier=version==1;
        result.completedThrough=json.get("completedThrough").getAsInt();
        if(json.has("retryHeight")){result.retryHeight=json.get("retryHeight").getAsDouble();if(!Double.isFinite(result.retryHeight))throw new IllegalArgumentException("补放高度无效");}
        var rows=json.getAsJsonArray("entries");if(rows.size()>100_000)throw new IllegalArgumentException("遗留位置记录过多");
        for(var value:rows){var row=value.getAsJsonObject();var pos=new BlockPos(row.get("x").getAsInt(),row.get("y").getAsInt(),row.get("z").getAsInt());
            String state=row.get("state").getAsString(),wanted=row.get("wanted").getAsString(),reason=row.get("reason").getAsString();
            if(!Set.of("waiting","retrying","failed").contains(state)||wanted.length()>4096||reason.length()>2048||result.entries.containsKey(pos))throw new IllegalArgumentException("遗留位置记录无效");
            result.entries.put(pos,new Entry(pos,wanted,reason,state));
        }return result;
    }
}
