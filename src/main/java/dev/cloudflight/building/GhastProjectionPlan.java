package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.materials.MaterialCache;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement.RequiredEnabled;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;

/** A client-thread snapshot. Projected and real block states are only read, in bounded tick slices. */
public final class GhastProjectionPlan {
    private record Bounds(BlockPos min, BlockPos max) {
        boolean contains(BlockPos p) {
            return p.getX() >= min.getX() && p.getX() <= max.getX() && p.getY() >= min.getY()
                && p.getY() <= max.getY() && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
        }
    }
    private final Minecraft mc = Minecraft.getInstance();
    private final Level world = mc.level, preview = SchematicWorldHandler.getSchematicWorld();
    private final SchematicPlacement placement = DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
    final MapArtWork map;
    private final BuildProjectData.Project mapProject;
    private final Map<Long,List<BlockPos>> sourceChunks=new HashMap<>();
    private final Map<Integer,Set<BlockPos>> tallByLayer=new HashMap<>();
    Set<BlockPos> tallAt(int y){return tallByLayer.getOrDefault(y,Set.of());}
    static double blockTop(net.minecraft.world.level.BlockGetter world,BlockPos p,BlockState state){
        if(state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.HALF)==DoubleBlockHalf.LOWER)return 2;
        var shape=state.getCollisionShape(world,p);
        return shape.isEmpty()?0:shape.max(net.minecraft.core.Direction.Axis.Y);
    }
    private final Map<Long,Set<BlockPos>> requiredEchoes=new HashMap<>();
    void requireEcho(BlockPos pos){requiredEchoes.computeIfAbsent(chunkKey(pos.getX()>>4,pos.getZ()>>4),key->new HashSet<>()).add(pos);}
    Set<BlockPos> requiredEchoes(int chunkX,int chunkZ){return requiredEchoes.getOrDefault(chunkKey(chunkX,chunkZ),Set.of());}
    static long chunkKey(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    List<BlockPos> chunkTargets(int x,int z){return sourceChunks.getOrDefault(chunkKey(x,z),List.of());}
    boolean contains(BlockPos pos){return boxes.stream().anyMatch(box->box.contains(pos));}
    BlockState wantedAt(BlockPos p){
        var row=targets.get(p.getY());var planned=row==null?null:row.get(p);
        if(planned!=null || map!=null)return planned;
        if(!done||!contains(p))return null;
        var state=projected.getBlockState(p);return state.isAir()?null:state;
    }
    void markNeeded(BlockPos p,BlockState state){targets.computeIfAbsent(p.getY(),k->new LinkedHashMap<>()).put(p.immutable(),state);}
    void reconcileReceipts(Map<BlockPos,BlockState> receipts,Set<BlockPos> pendingEvidence){
        for(var receipt:receipts.entrySet()){
            var pos=receipt.getKey();var wanted=wantedAt(pos);if(wanted==null)continue;
            var actual=world.hasChunkAt(pos)?world.getBlockState(pos):null;
            if(actual!=null && matchesAt(pos,wanted,receipt.getValue()) && matchesAt(pos,wanted,actual)){
                pendingEvidence.remove(pos);var row=targets.get(pos.getY());
                if(row!=null && row.remove(pos)!=null && row.isEmpty())targets.remove(pos.getY());
            }else{
                markNeeded(pos,wanted);
                if(actual==receipt.getValue())pendingEvidence.remove(pos);else pendingEvidence.add(pos);
            }
        }
    }
    private final Set<BlockPos> obstructed=new HashSet<>();
    final Set<BlockPos> manualTargets=new LinkedHashSet<>();
    private final GhastTargetWorld targetWorld;
    private final fi.dy.masa.litematica.world.WorldSchematic projected;
    private final List<Bounds> boxes;
    private List<Bounds> others;
    private final String transform;
    private final Map<BlockState,List<ItemStack>> costs = new IdentityHashMap<>();
    private final Set<net.minecraft.world.item.Item> buildItems=new LinkedHashSet<>();
    private final NavigableMap<Integer,Map<ItemStackTemplate,Long>> layers = new TreeMap<>();
    GhastDeferredWork materialLedger;
    private final Map<net.minecraft.world.item.Item,Long> deferredCosts=new LinkedHashMap<>();
    private final NavigableMap<Integer,Map<BlockPos,BlockState>> targets = new TreeMap<>();
    private Map<BlockPos,Map<net.minecraft.world.item.Item,Long>> cachedCosts;
    private Map<BlockPos,BlockState> observedStates;
    private final List<LayerRoute.Point> firstTargets = new ArrayList<>();
    private Iterator<BlockPos> cells = Collections.emptyIterator();
    private int boxIndex = -1, firstY = Integer.MAX_VALUE;
    private int highestPlaced=Integer.MIN_VALUE;
    private long visited, targetCells, missing, wrongState, unknown, unknownCost, unsupportedSource;
    private boolean done;
    private String route = "";
    private List<String> batch = List.of();

    public GhastProjectionPlan(){this(null);}
    public GhastProjectionPlan(BuildProjectData.Project project){this(project,null);}
    GhastProjectionPlan(BuildProjectData.Project project,MapArtWork previous) {
        mapProject=project!=null&&project.type()==BuildProjectData.Type.MAP_ART?project:null;
        map=mapProject==null?null:previous!=null?previous:new MapArtWork(mapProject);
        if(map!=null){
            if(mc.player==null||world==null)throw new IllegalStateException("等待进入地图画所在世界");
            targetWorld=new GhastTargetWorld(mc,null);projected=targetWorld.world();boxes=List.of();others=otherBounds();transform=project.fingerprint();return;
        }
        if (mc.player == null || world == null || preview == null) throw new IllegalStateException("等待进入投影所在的世界");
        if (placement == null || !placement.isEnabled()) throw new IllegalStateException("请在 Litematica 中选中已启用的投影");
        targetWorld=new GhastTargetWorld(mc,placement);projected=targetWorld.world();
        boxes = bounds(placement);
        if (boxes.isEmpty()) throw new IllegalStateException("所选投影没有已启用的子区域");
        others = otherBounds();
        transform = signature();
    }

    private static List<Bounds> bounds(SchematicPlacement p) {
        return p.getSubRegionBoxes(RequiredEnabled.PLACEMENT_ENABLED).entrySet().stream().sorted(Map.Entry.comparingByKey())
            .map(e -> { var a=e.getValue().getPos1(); var b=e.getValue().getPos2();
                return new Bounds(new BlockPos(Math.min(a.getX(),b.getX()), Math.min(a.getY(),b.getY()), Math.min(a.getZ(),b.getZ())),
                    new BlockPos(Math.max(a.getX(),b.getX()), Math.max(a.getY(),b.getY()), Math.max(a.getZ(),b.getZ()))); }).toList();
    }

    void window(Map<BlockPos,BlockState> blocks){
        var obstacles=otherBounds();
        if(blocks.keySet().stream().anyMatch(p->obstacles.stream().anyMatch(b->b.contains(p))))throw new IllegalStateException("地图画当前施工段与其他投影重叠");
        for(var state:new LinkedHashSet<>(blocks.values())){
            for(var stack:placementCosts(state))buildItems.add(stack.getItem());
        }
        targetWorld.window(blocks);targets.clear();blocks.forEach((p,b)->targets.computeIfAbsent(p.getY(),k->new LinkedHashMap<>()).put(p,b));
    }
    boolean obstructed(BlockPos p){return obstructed.contains(p);}
    boolean boundScene(){
        boolean attached=current();
        if(!attached){
            var manager=DataManager.getSchematicPlacementManager();var selected=manager.getSelectedSchematicPlacement();
            if(mc.level!=world || map!=null || !transform.equals(signature()) || selected!=null && selected!=placement
                    && (manager.getAllSchematicsPlacements().contains(placement) || !fingerprint().equals(fingerprint(selected))))
                throw new IllegalStateException("投影身份、位置或维度冲突，请核对绑定工程");
            return false;
        }
        checkOtherBounds(otherBounds());return true;
    }
    private void checkOtherBounds(List<Bounds> live){
        if(others.equals(live))return;
        for(var box:live)if(!others.contains(box) && (map!=null
                ? targets.values().stream().anyMatch(row->row.keySet().stream().anyMatch(box::contains))
                : sourceChunks.values().stream().anyMatch(row->row.stream().anyMatch(box::contains))))
            throw new IllegalStateException("施工目标与其他投影重叠，请核对绑定工程");
        others=live;
    }
    private List<Bounds> otherBounds() {
        return DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().stream()
            .filter(p -> (map!=null ? !BuildProjects.samePlacement(mapProject,p) : p!=placement) && p.isEnabled()).flatMap(p -> bounds(p).stream()).toList();
    }
    public net.minecraft.world.phys.AABB enclosingBox(){
        int minX=Integer.MAX_VALUE,minY=minX,minZ=minX,maxX=Integer.MIN_VALUE,maxY=maxX,maxZ=maxX;
        for(var box:boxes){
            minX=Math.min(minX,box.min.getX());minY=Math.min(minY,box.min.getY());minZ=Math.min(minZ,box.min.getZ());
            maxX=Math.max(maxX,box.max.getX());maxY=Math.max(maxY,box.max.getY());maxZ=Math.max(maxZ,box.max.getZ());
        }
        return new net.minecraft.world.phys.AABB(minX,minY,minZ,maxX+1,maxY+1,maxZ+1);
    }
    public net.minecraft.world.phys.AABB approachBox(double reach){
        return GhastRepairRoute.obstacleBounds(enclosingBox(),others.stream().map(b->new net.minecraft.world.phys.AABB(
            b.min.getX(),b.min.getY(),b.min.getZ(),b.max.getX()+1,b.max.getY()+1,b.max.getZ()+1)).toList(),reach);
    }

    private String signature() {
        return signature(placement);
    }
    private static String signature(SchematicPlacement placement) {
        var state = new StringBuilder().append(placement.getOrigin()).append(placement.getRotation()).append(placement.getMirror());
        placement.getEnabledRelativeSubRegionPlacements().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e ->
            state.append(e.getKey()).append(e.getValue().getPos()).append(e.getValue().getRotation()).append(e.getValue().getMirror()));
        return state.toString();
    }

    public void tick() {
        if (done) return;
        if(map!=null){
            if(!current())throw new IllegalStateException("地图画工程或维度已变化");
            if(!map.prepare(world))return;
            map.advance();
            var blocks=map.window(world,128,false,0,0,true);window(blocks);targetCells=map.total();
            for(var e:blocks.entrySet())for(var item:costs.get(e.getValue()))if(!item.isEmpty()){
                layers.computeIfAbsent(e.getKey().getY(),k->new LinkedHashMap<>()).merge(MinecraftCompat.unitStack(item),(long)item.getCount(),Long::sum);
            }
            done=true;return;
        }
        if (mc.level != world || mc.player == null || preview != SchematicWorldHandler.getSchematicWorld() || !placement.isEnabled()
                || DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement() != placement || !signature().equals(transform))
            throw new IllegalStateException("投影或世界发生变化，请重新核算");
        if(boxIndex==-1){
            for(var b:boxes){
                long volume=Math.multiplyExact(Math.multiplyExact(1L+b.max.getX()-b.min.getX(),1L+b.max.getY()-b.min.getY()),1L+b.max.getZ()-b.min.getZ());
                if(volume>Integer.MAX_VALUE)throw new IllegalArgumentException("单个投影区域超过普通建筑的 32 位索引范围，请选择立体地图画或拆分原理图");
            }
        }
        long until = System.nanoTime() + 2_500_000L;
        for (int n=0; n<4096; n++) {
            if ((n & 63) == 0 && System.nanoTime() >= until) return;
            if (!cells.hasNext()) {
                if (++boxIndex == boxes.size()) {
                    if (!otherBounds().equals(others)) throw new IllegalStateException("其他投影发生变化，请重新核算");
                    finish();requiredEchoes.clear();
                    done = true;
                    break;
                }
                Bounds box=boxes.get(boxIndex);
                cells=BlockPos.betweenClosed(box.min,box.max).iterator();
            }
            var p=cells.next();
            boolean repeated=false;
            for (int i=0;i<boxIndex;i++) if (boxes.get(i).contains(p)) { repeated=true; break; }
            if (!repeated) inspect(p);
        }
    }

    private void inspect(BlockPos p) {
        visited++;
        targetWorld.prepare(p);
        var wanted=projected.getBlockState(p);
        if (wanted.isAir()) return;
        targetCells++;
        sourceChunks.computeIfAbsent(chunkKey(p.getX()>>4,p.getZ()>>4),k->new ArrayList<>()).add(p.immutable());
        if (others.stream().anyMatch(b -> b.contains(p)) || !world.hasChunkAt(p)) { unknown++; return; }
        var materials=placementCosts(wanted);
        for(var material:materials)if(!material.isEmpty())buildItems.add(material.getItem());
        var actual=world.getBlockState(p);
        if(cachedCosts==null){cachedCosts=new HashMap<>();observedStates=new HashMap<>();}
        cachedCosts.put(p.immutable(),Map.of());observedStates.put(p.immutable(),actual);
        if(blockTop(world,p,actual)>1 || blockTop(projected,p,wanted)>1)
            tallByLayer.computeIfAbsent(p.getY(),k->new LinkedHashSet<>()).add(p.immutable());
        boolean matched=matchesAt(p,wanted,actual);
        if(matched || wanted.is(actual.getBlock()))highestPlaced=Math.max(highestPlaced,p.getY());
        if (matched){if(requiredEchoes(p.getX()>>4,p.getZ()>>4).contains(p))addTarget(p);return;}
        if (wanted.is(Blocks.GRASS_BLOCK) && actual.is(Blocks.DIRT)) {
            var above=p.above(); var cover=world.getBlockState(above);
            if (cover.canOcclude() && cover.isCollisionShapeFullBlock(world,above)) {
                // Exposed grass covered by an extra block must be revisited after the cover clears.
                if (!projected.getBlockState(above).is(cover.getBlock())) {wrongState++;obstructed.add(p.immutable());addTarget(p);}
                return;
            }
        }
        boolean topUp=wanted.getBlock() instanceof SlabBlock && actual.is(wanted.getBlock())
            && wanted.getValue(SlabBlock.TYPE)==SlabType.DOUBLE && actual.getValue(SlabBlock.TYPE)!=SlabType.DOUBLE;
        if (actual.is(wanted.getBlock()) && !topUp) {
            wrongState++; addTarget(p);
            return;
        }
        missing++;
        if(!addTarget(p) || GhastPlacement.secondary(wanted))return;
        boolean known=false;
        for (var material:materials) if (!material.isEmpty()) {
            known=true;
            countMaterial(p,material,topUp?1L:material.getCount());
        }
        if(!known)unknownCost++;
    }

    private boolean addTarget(BlockPos p) {
        targets.computeIfAbsent(p.getY(), ignored -> new LinkedHashMap<>()).put(p.immutable(), projected.getBlockState(p));
        var wanted=projected.getBlockState(p);var actual=world.getBlockState(p);
        if(manualPlacementReason(p,wanted,actual)!=null){manualTargets.add(p.immutable());return false;}
        GhastBuildTools.consumables(wanted,actual,(item,n)->{
            buildItems.add(item);
            long included=actual.is(wanted.getBlock())?0:costs.getOrDefault(wanted,List.of()).stream().filter(stack->stack.is(item)).mapToLong(ItemStack::getCount).sum();
            if(n>included)countMaterial(p,new ItemStack(item),n-included);
        });
        if(p.getY()<firstY) { firstY=p.getY(); firstTargets.clear(); }
        if(p.getY()==firstY) firstTargets.add(new LayerRoute.Point(p.getX()+.5,p.getZ()+.5));
        return true;
    }

    private void finish() {
        unsupportedSource=targets.values().stream().flatMap(row->row.entrySet().stream())
            .filter(e->!hasSupport(projected,e.getKey(),e.getValue())).count();
        if (!firstTargets.isEmpty()) {
            double reach=Math.max(0,mc.player.blockInteractionRange()-.25);
            // Preview uses a planned 3.5-block eye-to-click height. Flight must recompute from actual pose.
            double horizontal=Math.sqrt(Math.max(0,reach*reach-3.5*3.5));
            if (horizontal>0) {
                var result=LayerRoute.plan(firstTargets,new LayerRoute.Point(mc.player.getX(),mc.player.getZ()),horizontal,4);
                var next=result.stops().getFirst();
                route="Y"+firstY+"  ·  "+result.stops().size()+" 个工位  ·  水平约 "+Math.round(result.distance())
                    +" 格（几何预估）\n首个工位眼位 X/Z · "+String.format(Locale.ROOT,"%.1f / %.1f",next.x(),next.z());
            } else route="当前距离不能覆盖计划打印高度";
        } else route=unknown==0?"当前没有需要补放的工位":"待勘测区完成后重算工位";
        batch=looseBatch();
    }

    private List<String> looseBatch() {
        Map<ItemStackTemplate,Long> held=new HashMap<>(), room=new HashMap<>(), order=new LinkedHashMap<>();
        int empty=0;
        for(int i=0;i<36;i++) {
            var stack=mc.player.getInventory().getItem(i);
            if(stack.isEmpty()) { empty++; continue; }
            var key=MinecraftCompat.unitStack(stack);
            held.merge(key,(long)stack.getCount(),Long::sum);
            room.merge(key,(long)Math.max(0,stack.getMaxStackSize()-stack.getCount()),Long::sum);
            var box=stack.get(DataComponents.CONTAINER);
            if(box!=null && stack.getItem() instanceof net.minecraft.world.item.BlockItem block && block.getBlock() instanceof ShulkerBoxBlock)
                for(var inside:box.nonEmptyItems()) held.merge(inside.withCount(1),(long)inside.count(),Long::sum);
        }
        int free=Math.max(0,empty-2);
        for(var layer:layers.values()) {
            boolean complete=true;
            var entries=layer.entrySet().stream().sorted(Map.Entry.comparingByValue()).toList();
            for(var entry:entries) {
                var key=entry.getKey();
                long already=Math.min(held.getOrDefault(key,0L),entry.getValue());
                held.merge(key,-already,Long::sum);
                long need=entry.getValue()-already, partial=room.getOrDefault(key,0L);
                if(need==0) continue;
                int max=key.create().getMaxStackSize();
                long take=Math.min(need,partial+(long)free*max);
                if(take<need) complete=false;
                if(take==0) continue;
                int slots=(int)Math.ceilDiv(Math.max(0,take-partial),(long)max);
                free-=slots;
                room.put(key,partial+(long)slots*max-take);
                order.merge(key,take,Long::sum);
            }
            if(!complete) break;
        }
        List<String> lines=new ArrayList<>();
        if(order.isEmpty()) lines.add(layers.isEmpty()?"已核算部分无需申请散料":empty<=2?"收货余位不足，或建材已随身携带":"现有随身建材可覆盖已核算需求");
        else order.forEach((key,n)->lines.add(key.create().getHoverName().getString()+" × "+n));
        return List.copyOf(lines);
    }

    public boolean done() { return done; }
    String activityProgress(){return map!=null?map.location():Long.toString(visited);}
    public String name() { return map!=null?mapProject.name():placement.getName(); }
    public String progress() { if(map!=null)return !done?"正在读取并校验地图画高度场":"地图画 "+map.location()+" · 全图 "+map.total()+" 格";return done ? "目标 "+targetCells+" 格  ·  缺块 "+missing+"  ·  状态待核 "+wrongState
        : "核算中，已检查 "+visited+" 格"; }
    public String route() { return route; }
    public List<String> batch() { return batch; }
    public String omissions() { return "待勘测或重叠 "+unknown+" 格  ·  用料待核 "+unknownCost+" 格"
        +(unsupportedSource>0?"  ·  原图缺支撑 "+unsupportedSource+" 格":""); }
    public NavigableMap<Integer,Map<BlockPos,BlockState>> targets() { return Collections.unmodifiableNavigableMap(targets); }
    public static boolean hasSupport(net.minecraft.world.level.LevelReader world,BlockPos pos,BlockState wanted) {
        return wanted.canSurvive(world,pos)
            && (!(wanted.getBlock() instanceof FallingBlock) || !FallingBlock.isFree(world.getBlockState(pos.below())));
    }
    /** Missing-block support rules must not prevent the printer from removing a wrong block. */
    public static boolean requiresRepair(BlockState wanted,BlockState actual) {
        return !actual.hasBlockEntity() && !actual.isAir() && !actual.canBeReplaced() && !matches(wanted,actual)
            && GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.REBUILD;
    }
    public static boolean canWork(net.minecraft.world.level.LevelReader world,BlockPos pos,BlockState wanted) {
        // Beds and doors create their second half from the primary placement; it cannot consume another item.
        boolean secondary=GhastPlacement.secondary(wanted);
        var actual=world.getBlockState(pos);
        if(secondary && actual.is(wanted.getBlock()) || repairProtection(world,pos,wanted,actual)!=null)return false;
        return requiresRepair(wanted,actual) || !secondary && hasSupport(world,pos,wanted);
    }
    public int highestPlaced(){return highestPlaced;}
    /** Layered handoff continues the highest already-built layer, or the first unbuilt layer above it. */
    public static OptionalInt startingLayer(NavigableMap<Integer,Map<BlockPos,BlockState>> remaining,int highestPlaced){
        if(remaining.isEmpty())return OptionalInt.empty();
        var next=highestPlaced==Integer.MIN_VALUE?remaining.firstKey():remaining.ceilingKey(highestPlaced);
        return next==null?OptionalInt.empty():OptionalInt.of(next);
    }
    /** Finish the lowest supported work; a failed placement is not a future support dependency. */
    public static OptionalInt buildableLayer(NavigableMap<Integer,Map<BlockPos,BlockState>> remaining,int currentLayer,net.minecraft.world.level.LevelReader world,Set<BlockPos> deferred) {
        for(var layer:remaining.entrySet()) {
            int failed=0;
            for(var target:layer.getValue().entrySet()) {
                if(!canWork(world,target.getKey(),target.getValue()))continue;
                if(!deferred.contains(target.getKey()))return OptionalInt.of(layer.getKey());
                failed++;
            }
            if(failed>0)throw new IllegalStateException("Y"+layer.getKey()+" 仍有 "+failed+" 格有支撑但放置未确认，已停在 Y"+currentLayer+"，避免继续向上空跑；请查看该层放置诊断");
        }
        return OptionalInt.empty();
    }
    public NavigableMap<Integer,Map<ItemStackTemplate,Long>> materials() { return Collections.unmodifiableNavigableMap(layers); }
    private void countMaterial(BlockPos pos,ItemStack material,long n){
        if(cachedCosts!=null){var cost=new LinkedHashMap<>(cachedCosts.getOrDefault(pos,Map.of()));cost.merge(material.getItem(),n,Long::sum);cachedCosts.put(pos.immutable(),Map.copyOf(cost));}
        if(materialLedger!=null&&materialLedger.excluded(pos)){
            if(!materialLedger.failed(pos))deferredCosts.merge(material.getItem(),n,Long::sum);
        }else layers.computeIfAbsent(pos.getY(), ignored->new LinkedHashMap<>()).merge(MinecraftCompat.unitStack(material),n,Long::sum);
    }
    Map<net.minecraft.world.item.Item,Long> previewDemand(){
        int first=map==null?startingLayer(targets,highestPlaced).orElse(Integer.MAX_VALUE):Integer.MIN_VALUE;
        var needed=new LinkedHashMap<>(deferredCosts);
        layers.tailMap(first,true).values().forEach(row->row.forEach((item,n)->needed.merge(item.item().value(),n,Long::sum)));
        return needed;
    }
    boolean materialStateChanged(BlockPos pos,BlockState actual){return observedStates!=null&&observedStates.get(pos)!=actual;}
    void materialObserved(BlockPos pos,BlockState actual,Map<net.minecraft.world.item.Item,Long> cost){
        if(cachedCosts==null)return;observedStates.put(pos.immutable(),actual);cachedCosts.put(pos.immutable(),Map.copyOf(cost));
    }
    Map<net.minecraft.world.item.Item,Long> cachedDemand(Set<BlockPos> positions){
        if(cachedCosts==null)return null;
        var result=new LinkedHashMap<net.minecraft.world.item.Item,Long>();
        for(var pos:positions)cachedCosts.getOrDefault(pos,Map.of()).forEach((item,n)->result.merge(item,n,Long::sum));
        return result;
    }
    public long unknown() { return unknown; }
    private static boolean places(BlockState wanted,ItemStack stack){
        return !stack.isEmpty() && stack.getItem() instanceof BlockItem item && (item.getBlock()==wanted.getBlock()
            || item instanceof StandingAndWallBlockItem && Item.BY_BLOCK.get(wanted.getBlock())==item);
    }
    List<ItemStack> placementCosts(BlockState wanted){
        return costs.computeIfAbsent(wanted,state->{
            if(state.is(Blocks.FARMLAND) || state.is(Blocks.DIRT_PATH))return List.of();
            var cache=MaterialCache.getInstance();
            for(var part:cache.getItems(state))if(places(state,part))return List.of(part);
            var primary=cache.getRequiredBuildItemForState(state);
            return places(state,primary)?List.of(primary):List.of();
        });
    }
    private static String repairProtection(net.minecraft.world.level.LevelReader world,BlockPos pos,BlockState wanted,BlockState actual){
        return GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.REBUILD?GhastMiningGuard.protectionAt(world,pos,actual):null;
    }
    String manualPlacementReason(BlockPos pos,BlockState wanted,BlockState actual){
        var protection=repairProtection(world,pos,wanted,actual);if(protection!=null)return protection;
        return !GhastPlacement.secondary(wanted) && placementCosts(wanted).isEmpty() && !GhastBuildTools.toggleOnly(wanted,actual) && GhastBuildTools.adjustmentItem(wanted,actual)==null
            ?"无可直接放置此方块的施工物品，需转换、组合或人工放置":null;
    }
    public long unknownCost() { return unknownCost; }
    public long unsupportedSource() { return unsupportedSource; }
    public long totalTargets(){return targetCells;}
    public Set<net.minecraft.world.item.Item> buildItems(){return Collections.unmodifiableSet(buildItems);}
    public fi.dy.masa.litematica.world.WorldSchematic projectedWorld(){return projected;}
    public String fingerprint() { return map!=null?transform:placement.getSchematicFile()+"|"+transform; }
    public static String fingerprint(SchematicPlacement placement){return placement.getSchematicFile()+"|"+signature(placement);}
    public boolean current() {
        if(map!=null){var p=dev.cloudflight.building.GhastBuilder.active()?BuildProjects.running():BuildProjects.selected();return mc.level==world&&p!=null&&p.id().equals(mapProject.id())&&p.type()==BuildProjectData.Type.MAP_ART;}
        return mc.level==world && DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement()==placement
            && placement.isEnabled() && placement.isRenderingEnabled() && DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().contains(placement)
            && placement.getEnabledRelativeSubRegionPlacements().values().stream().allMatch(p->p.isRenderingEnabled())
            && fi.dy.masa.litematica.config.Configs.Visuals.ENABLE_RENDERING.getBooleanValue()
            && fi.dy.masa.litematica.config.Configs.Visuals.ENABLE_SCHEMATIC_RENDERING.getBooleanValue()
            && fi.dy.masa.litematica.config.Configs.Visuals.ENABLE_SCHEMATIC_BLOCKS.getBooleanValue()
            && preview==SchematicWorldHandler.getSchematicWorld() && signature().equals(transform);
    }
    public static boolean matches(BlockState wanted,BlockState actual) {
        return matches(wanted,actual,false);
    }
    public static boolean matches(BlockState wanted,BlockState actual,boolean grassHasExpectedCover) {
        if(wanted.is(Blocks.DIRT) && actual.is(Blocks.GRASS_BLOCK))return true;
        if(grassHasExpectedCover && wanted.is(Blocks.GRASS_BLOCK) && actual.is(Blocks.DIRT))return true;
        return GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.MATCH;
    }
    /** Client-thread check: covered grass naturally decays beneath the planned floor. */
    public boolean matchesAt(BlockPos p,BlockState wanted,BlockState actual) {
        if(map!=null)return wanted.equals(actual);
        if(!wanted.is(Blocks.GRASS_BLOCK) || !actual.is(Blocks.DIRT))return matches(wanted,actual);
        var above=p.above();var cover=world.getBlockState(above);
        return matches(wanted,actual,cover.canOcclude() && cover.isCollisionShapeFullBlock(world,above)
            && projected.getBlockState(above).is(cover.getBlock()));
    }
}
