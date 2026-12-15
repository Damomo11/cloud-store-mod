package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.building.GhastProjectionPlan.LayerZone;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;

/** Persistent one-upper-layer retry ledger, independent of route and connection lifetimes. */
public final class GhastDeferredWork {
    public record Entry(BlockPos pos,String wanted,String reason,String state){
        JsonObject json(){
            var row=new JsonObject();row.addProperty("x",pos.getX());row.addProperty("y",pos.getY());row.addProperty("z",pos.getZ());
            row.addProperty("wanted",wanted);row.addProperty("reason",reason);row.addProperty("state",state);return row;
        }
    }
    private static final Set<String> STATES=Set.of("waiting","retrying","failed","unverified","route_pending");
    enum Category {
        UNSUPPORTED("不支持自动放置"), CONDITIONS("支撑或现场条件未满足"), PROTECTED("保护禁拆"), OTHER("材料不足或其他"), SKIPPED("起层以下跳过"), CHANGED("已核对区域发生变化");
        final String label;
        Category(String label){this.label=label;}
        static Category of(String reason){
            if(reason.contains("已越过楼层"))return SKIPPED;
            if(reason.startsWith("已核对区域"))return CHANGED;
            if(reason.contains("禁止自动拆除")||reason.contains("不可破坏"))return PROTECTED;
            if(reason.startsWith(GhastProjectionPlan.NO_PLACEMENT_ITEM)||reason.startsWith("需要外部环境或生成条件")
                    ||reason.startsWith("需方块实体数据")||reason.startsWith("没有安全的状态交互"))return UNSUPPORTED;
            for(var text:List.of("支撑","放置条件","通道","可见","可达","补放","补试","安全出口","交互距离","遮挡","现场条件","等待服务端方块或区块确认"))
                if(reason.contains(text))return CONDITIONS;
            return OTHER;
        }
    }
    private final Map<BlockPos,Entry> entries=new LinkedHashMap<>();
    // Keep the existing positions in insertion order. Status changes never add a second position.
    private final Map<LayerZone,Set<BlockPos>> byZone=new HashMap<>();
    private final Set<BlockPos> changed=new LinkedHashSet<>();
    private final long[] retained=new long[Category.values().length];
    private BuildZoneGrid.ZoneId retryZone;
    private int retryLayer;
    int size(){return entries.size();}
    void clearChanges(){changed.clear();}
    Map<BlockPos,Entry> changes(boolean all){
        var result=new LinkedHashMap<BlockPos,Entry>();
        if(all)result.putAll(entries);else for(var p:changed)result.put(p,entries.get(p));
        changed.clear();return result;
    }
    private void put(Entry entry){
        var previous=entries.put(entry.pos(),entry);
        if(previous==null)index(entry.pos());
        if(!entry.equals(previous)){count(previous,-1);count(entry,1);changed.add(entry.pos());}
    }
    private static LayerZone key(BlockPos pos){return new LayerZone(pos.getY(),BuildZoneGrid.ZoneId.of(pos));}
    private void index(BlockPos pos){byZone.computeIfAbsent(key(pos),k->new LinkedHashSet<>()).add(pos);}
    private void count(Entry entry,int delta){if(isFailure(entry))retained[Category.of(entry.reason()).ordinal()]+=delta;}
    private int completedThrough=Integer.MIN_VALUE;
    private double retryHeight=Double.NaN;
    private boolean legacyFrontier;
    public int completedThrough(){return completedThrough;}
    GhastDeferredWork forMaterials(int layer,int start,Predicate<BlockPos> unchanged){
        var copy=new GhastDeferredWork();
        if(layer>start)copy.completed(layer-1);
        // The new journal may already have written the original ledger during the initial scan.
        for(var e:entries.values()){
            if(e.pos().getY()>layer || !unchanged.test(e.pos()))copy.changed.add(e.pos());
            else copy.put(e.state().equals("retrying")?new Entry(e.pos(),e.wanted(),e.reason(),"waiting"):e);
        }
        return copy;
    }
    public void completed(int layer){completedThrough=Math.max(completedThrough,layer);}
    public double retryHeight(){return retryHeight;}
    public void retryHeight(double height){retryHeight=height;}
    boolean changedAfterCheck(BlockPos pos){var e=entries.get(pos);return e!=null&&Category.of(e.reason())==Category.CHANGED;}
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
    private static boolean isFailure(Entry entry){return entry!=null&&(entry.state().equals("failed")||entry.state().equals("unverified"));}
    public boolean failed(BlockPos pos){return isFailure(entries.get(pos));}
    public boolean retrying(){return entries.values().stream().anyMatch(e->e.state().equals("retrying"));}
    public List<Entry> entries(){return List.copyOf(entries.values());}
    public long failures(){return Arrays.stream(retained).sum();}
    Map<String,Long> retainedSummary(){
        var result=new LinkedHashMap<String,Long>();
        for(var category:Category.values())result.put(category.label,retained[category.ordinal()]);
        return result;
    }
    /** 0.10.64 could advance whole layers without ever leaving the previous work height. */
    public int recoverFrontier(int layer,double height){
        boolean old=legacyFrontier;legacyFrontier=false;
        if(!old || layer==Integer.MIN_VALUE || !Double.isFinite(height) || height>=layer)return layer;
        int firstUnreached=(int)Math.floor(height);
        entries.keySet().stream().filter(p->p.getY()>=firstUnreached).toList().forEach(this::resolved);
        completedThrough=Math.min(completedThrough,firstUnreached-1);retryHeight=Double.NaN;
        return firstUnreached;
    }
    public void resolved(BlockPos pos){
        if(retryZone!=null && pos.getY()==retryLayer && retryZone.contains(pos))return;
        // Chunk scans reuse a mutable cursor. Record the immutable key before the cursor advances.
        var removed=entries.remove(pos);if(removed==null)return;
        var key=key(pos);var positions=byZone.get(key);
        positions.remove(pos);if(positions.isEmpty())byZone.remove(key);
        count(removed,-1);changed.add(removed.pos());
    }
    void holdRetryZone(int height,BuildZoneGrid.ZoneId zone){retryLayer=height;retryZone=zone;}
    int finishRetryZone(Predicate<BlockPos> confirmed){
        var zone=Objects.requireNonNull(retryZone);retryZone=null;
        var matches=positionsIn(retryLayer,zone).stream().filter(confirmed).toList();
        matches.forEach(this::resolved);return matches.size();
    }
    private Set<BlockPos> positionsIn(int height,BuildZoneGrid.ZoneId zone){
        return byZone.getOrDefault(new LayerZone(height,zone),Set.of());
    }
    List<Entry> entriesIn(int height,BuildZoneGrid.ZoneId zone){
        return positionsIn(height,zone).stream().map(entries::get).toList();
    }
    long retainedIn(int height,BuildZoneGrid.ZoneId zone){
        return positionsIn(height,zone).size();
    }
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
    private Set<BlockPos> beginRetry(Predicate<Entry> selected){
        var result=new LinkedHashSet<BlockPos>();
        if(failures()==entries.size())return result;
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
        var json=header();var rows=new JsonArray();
        for(var e:entries.values())rows.add(e.json());
        json.add("entries",rows);return json;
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
    void restore(JsonObject row){
        var pos=new BlockPos(row.get("x").getAsInt(),row.get("y").getAsInt(),row.get("z").getAsInt());
        restoreEntry(new Entry(pos,row.get("wanted").getAsString(),row.get("reason").getAsString(),row.get("state").getAsString()));
    }
    void restoreEntry(Entry entry){
        var pos=entry.pos();
        if(!STATES.contains(entry.state())||entry.wanted().length()>4096||entry.reason().length()>2048||entries.putIfAbsent(pos,entry)!=null)
            throw new IllegalArgumentException("遗留位置记录无效");
        index(pos);count(entry,1);
    }
}
