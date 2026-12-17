package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.materials.MaterialCache;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement.RequiredEnabled;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import dev.cloudflight.building.BuildZoneGrid.ZoneId;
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
import net.minecraft.world.phys.AABB;

/** A client-thread snapshot. Projected and real block states are only read, in bounded tick slices. */
public final class GhastProjectionPlan {
    static final String NO_PLACEMENT_ITEM="无可直接放置此方块的施工物品，需转换、组合或人工放置";
    public enum ZoneScan { READY, WAITING_CHUNKS }
    enum ZonePass { ALL, WORK, SEAM, RETRY }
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
    void requireEcho(BlockPos pos){if(!zoned())requiredEchoes.computeIfAbsent(chunkKey(pos.getX()>>4,pos.getZ()>>4),key->new HashSet<>()).add(pos);}
    Set<BlockPos> requiredEchoes(int chunkX,int chunkZ){return requiredEchoes.getOrDefault(chunkKey(chunkX,chunkZ),Set.of());}
    static long chunkKey(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    // ClientLevel.hasChunk can report true even when the client cache has no block data.
    boolean loaded(BlockPos pos){return world.getChunkSource().hasChunk(pos.getX()>>4,pos.getZ()>>4);}
    List<BlockPos> chunkTargets(int x,int z){return sourceChunks.getOrDefault(chunkKey(x,z),List.of());}
    private static boolean includes(AABB box,BlockPos pos){return box.contains(pos.getX(),pos.getY(),pos.getZ());}
    boolean contains(BlockPos pos){
        for(var box:boxes)if(includes(box,pos))return true;
        return false;
    }
    BlockState wantedAt(BlockPos p){
        var row=targets.get(p.getY());var planned=row==null?null:row.get(p);
        if(planned!=null || map!=null)return planned;
        if(!done || (zoned()?observedStates==null || !observedStates.containsKey(p):!contains(p)))return null;
        var state=projected.getBlockState(p);return state.isAir()?null:state;
    }
    void markNeeded(BlockPos p,BlockState state){targets.computeIfAbsent(p.getY(),k->new LinkedHashMap<>()).put(p.immutable(),state);}
    void reconcileReceipts(Map<BlockPos,BlockState> receipts,Set<BlockPos> pendingEvidence){
        for(var receipt:receipts.entrySet()){
            var pos=receipt.getKey();var wanted=wantedAt(pos);if(wanted==null)continue;
            var actual=loaded(pos)?world.getBlockState(pos):null;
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
    final BuildMaterialRules rules;
    private final fi.dy.masa.litematica.world.WorldSchematic projected;
    private final List<AABB> boxes;
    private List<BuildZoneGrid.NamedBounds> others;
    private final BuildZoneGrid grid;
    private final int firstWorkY;
    private BuildZoneIndex zoneIndex;
    final BuildZoneIndex.Counts counts=new BuildZoneIndex.Counts();
    BuildMaterialResume materialEdit;
    private Map<Item,Long> offlineDemand;
    private static final class ZoneEstimate {
        final Map<BlockState,long[]> missing=new HashMap<>();
        int matched,unseen;
    }
    private final Map<LayerZone,ZoneEstimate> estimates=new LinkedHashMap<>();
    private int materialStart;
    private long knownRemaining,unseenCells,unseenZones;
    private ZoneId focusedZone;
    private int zoneSelected;
    private long unverifiedZones;
    private boolean zoneSeam;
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
        this(project,previous,false,null);
    }
    GhastProjectionPlan(BuildProjectData.Project project,MapArtWork previous,boolean forceZoning,Integer startLayer) {
        firstWorkY=startLayer==null?Integer.MIN_VALUE:startLayer;
        mapProject=project!=null&&project.type()==BuildProjectData.Type.MAP_ART?project:null;
        rules=new BuildMaterialRules(project==null||mapProject!=null?new com.google.gson.JsonObject():project.materialRules());
        map=mapProject==null?null:previous!=null?previous:new MapArtWork(mapProject);
        if(map!=null){
            if(mc.player==null||world==null)throw new IllegalStateException("等待进入地图画所在世界");
            targetWorld=new GhastTargetWorld(mc,null);projected=targetWorld.world();boxes=List.of();grid=null;others=otherBounds();transform=project.fingerprint();return;
        }
        if (mc.player == null || world == null || preview == null) throw new IllegalStateException("等待进入投影所在的世界");
        if (placement == null || !placement.isEnabled()) throw new IllegalStateException("请在 Litematica 中选中已启用的投影");
        var worldBoxes=bounds(placement);
        boxes=List.copyOf(worldBoxes.values());
        if (boxes.isEmpty()) throw new IllegalStateException("所选投影没有已启用的子区域");
        others = otherBounds();
        BuildZoneGrid.requireDisjoint(boxes,others);
        grid=new BuildZoneGrid(boxes,chunk->world.getChunkSource().hasChunk(chunk.x(),chunk.z()),forceZoning||startLayer!=null);
        targetWorld=new GhastTargetWorld(mc,placement,rules);projected=targetWorld.world();
        if(zoned()){
            zoneIndex=new BuildZoneIndex(placement,worldBoxes,rules);
        }
        transform = signature();
    }

    static Map<String,AABB> bounds(SchematicPlacement placement){
        var result=new TreeMap<String,AABB>();
        placement.getSubRegionBoxes(RequiredEnabled.PLACEMENT_ENABLED).forEach((name,box)->result.put(name,BuildZoneGrid.box(box.getPos1(),box.getPos2())));
        return result;
    }

    void window(Map<BlockPos,BlockState> blocks){
        var obstacles=otherBounds();
        for(var other:obstacles)if(blocks.keySet().stream().anyMatch(pos->includes(other.box(),pos)))throw BuildZoneGrid.overlap(other);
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
    private void checkOtherBounds(List<BuildZoneGrid.NamedBounds> live){
        if(others.equals(live))return;
        if(map==null)BuildZoneGrid.requireDisjoint(boxes,live);
        else for(var other:live)if(!others.contains(other) && targets.values().stream().anyMatch(row->row.keySet().stream().anyMatch(pos->includes(other.box(),pos))))
            throw BuildZoneGrid.overlap(other);
        others=live;
    }
    private List<BuildZoneGrid.NamedBounds> otherBounds() {
        return DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().stream()
            .filter(p -> (map!=null ? !BuildProjects.samePlacement(mapProject,p) : p!=placement) && p.isEnabled())
            .flatMap(p -> bounds(p).values().stream().map(box->new BuildZoneGrid.NamedBounds(p.getName(),box))).toList();
    }
    public AABB enclosingBox(){
        return grid==null?new AABB(0,0,0,0,0,0):grid.bounds();
    }
    public AABB approachBox(double reach){
        return GhastRepairRoute.obstacleBounds(enclosingBox(),others.stream().map(BuildZoneGrid.NamedBounds::box).toList(),reach);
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
        if(zoned()){indexZones();return;}
        if(boxIndex==-1){
            for(var b:boxes){
                long volume=Math.multiplyExact(Math.multiplyExact((long)b.getXsize(),(long)b.getYsize()),(long)b.getZsize());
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
                var box=boxes.get(boxIndex);
                cells=BlockPos.betweenClosed((int)box.minX,(int)box.minY,(int)box.minZ,(int)box.maxX-1,(int)box.maxY-1,(int)box.maxZ-1).iterator();
            }
            var p=cells.next();
            boolean repeated=false;
            for (int index=0;index<boxIndex;index++) if (includes(boxes.get(index),p)) { repeated=true; break; }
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
        if (!loaded(p)) { unknown++; return; }
        inspectLoaded(p,wanted);
    }
    public boolean zoned(){return grid!=null && grid.zoned();}
    int minY(){return (int)grid.bounds().minY;}
    int maxY(){return (int)grid.bounds().maxY-1;}
    Set<ZoneId> zonesAt(int height){return counts.zonesAt(height);}
    int zoneTargets(int height,ZoneId zone){return counts.zoneTargets(height,zone);}
    long targetsFrom(int start){return counts.targetsFrom(start);}
    long unverifiedFrom(int height,Set<ZoneId> completed){return counts.unverifiedFrom(height,completed);}
    void restoreUnverified(long remaining){unverifiedZones=remaining;}
    public long unverifiedZones(){return unverifiedZones;}
    long preflightUnverifiedZones(){return unseenZones;}
    int zoneMatched(int height){return zoneSelected-targets.getOrDefault(height,Map.of()).size();}
    boolean zoneObserved(BlockPos pos){return observedStates!=null && observedStates.containsKey(pos);}
    boolean zoneSeam(){return zoneSeam;}
    void zoneVerified(){unverifiedZones--;}
    long preflightRemaining(){return knownRemaining+unseenCells;}
    int scopeStart(){return firstWorkY==Integer.MIN_VALUE?minY():firstWorkY;}
    Set<Item> remainingMaterials(int from){
        var result=new HashSet<Item>(deferredCosts.keySet());
        if(zoned()){
            var seen=new HashSet<BlockState>();
            estimates.forEach((zone,estimate)->{if(zone.layer()>=from)seen.addAll(estimate.missing.keySet());});
            var needs=new HashMap<Item,Long>();seen.forEach(state->addOfflineDemand(needs,state,1));
            result.addAll(needs.keySet());
        }else layers.tailMap(from,true).values().forEach(row->row.keySet().forEach(template->result.add(template.item().value())));
        return result;
    }
    int materialStart(){return materialStart;}
    BlockState sourceState(BlockPos pos){return zoneIndex.stateAt(pos,true);}
    BlockState indexedState(BlockPos pos){return zoneIndex.stateAt(pos);}
    // A heading from the local projection only. This never observes or credits an unloaded block.
    BlockPos nearestProjected(int height,ZoneId zone,BlockPos from){
        BlockPos[] nearest={null};
        zoneIndex.visitLayer(height,zone,false,(pos,z,state)->{
            if(nearest[0]==null || from.distSqr(pos)<from.distSqr(nearest[0]))nearest[0]=pos.immutable();
        });
        return nearest[0];
    }
    void reviewChunk(int x,int z,int top,BuildZoneIndex.Cell visitor){
        if(top>=scopeStart())zoneIndex.visitChunk(x,z,scopeStart(),top,visitor);
    }
    void reviewRestored(BuildZoneCheckpoint saved,BuildZoneIndex.Cell visitor){
        for(var entry:estimates.entrySet()){
            var key=entry.getKey();var value=entry.getValue();
            if(key.layer()<saved.start(this) || key.layer()>saved.layer()
                    || key.layer()==saved.layer()&&!saved.completed().contains(key.zone()))continue;
            if(value.matched+value.unseen<zoneTargets(key.layer(),key.zone()))
                zoneIndex.visitLayer(key.layer(),key.zone(),false,visitor);
        }
    }

    record LayerZone(int layer,ZoneId zone) {}
    record MaterialSlice(Map<Item,Long> demand,long scopedTargets,int selectedZones,long totalPendingZones,String startZone,String summary) {}

    List<LayerZone> upcomingZones(int limit,int start,ZoneId near,BuildZoneCheckpoint saved,boolean includeActive,int layerLimit){
        if(limit<=0)return List.of();
        var results=new ArrayList<LayerZone>();
        int first=saved==null||saved.indexPending()?start:saved.layer();
        int layers=0;
        for(var entry:counts.zonesByLayer.tailMap(first,true).entrySet()){
            int height=entry.getKey();
            Collection<ZoneId> indexed=entry.getValue().keySet();
            Collection<ZoneId> order;
            if(saved!=null && height==first && !saved.indexPending()){
                if(saved.pass()==ZonePass.RETRY)continue;
                var remaining=new LinkedHashSet<ZoneId>();
                if(saved.active()!=null && includeActive)remaining.add(saved.active());
                for(var zone:saved.order())if(!saved.completed().contains(zone) && (includeActive || !zone.equals(saved.active()))
                        && (saved.pass()!=ZonePass.WORK || !saved.seams().contains(zone)))remaining.add(zone);
                if(saved.pass()==ZonePass.WORK && !saved.seams().isEmpty())
                    remaining.addAll(BuildZoneGrid.orderForLayer(remaining.isEmpty()?near:remaining.getLast(),saved.seams()));
                order=remaining;
            }else order=BuildZoneGrid.orderForLayer(near,indexed);
            if(layerLimit>0){
                // A loaded, already matching floor costs no round. Active work counts even at its last zone.
                boolean active=!includeActive && height==first && saved!=null && saved.active()!=null;
                if(!active && order.stream().noneMatch(zone->!estimates.get(new LayerZone(height,zone)).missing.isEmpty()))continue;
                if(++layers>layerLimit)break;
            }
            for(var zone:order){
                results.add(new LayerZone(height,zone));near=zone;
                if(results.size()==limit)return results;
            }
        }
        return results;
    }
    MaterialSlice materialSlice(int count,Integer configuredStart,BuildZoneCheckpoint saved){
        return materialSlice(count,configuredStart,saved,false);
    }
    MaterialSlice materialSlice(int count,Integer configuredStart,BuildZoneCheckpoint saved,boolean byLayers){
        if(!done)throw new IllegalStateException("请等待投影索引完成后再核对备料范围");
        if(!zoned())return new MaterialSlice(Map.copyOf(previewDemand()),targets.values().stream().mapToLong(Map::size).sum(),0,0,"","小投影未启用分区 · 核对整座工程总料");
        int start=configuredStart==null?materialStart:configuredStart;
        if(saved!=null)saved.checkOrder(this);
        var near=ZoneId.of(mc.player.blockPosition());
        var selected=upcomingZones(byLayers?Integer.MAX_VALUE:count,start,near,saved,true,byLayers?count:0);
        long pending=saved==null?unverifiedFrom(start,Set.of()):unverifiedFrom(saved.layer(),saved.completed());
        var demand=new LinkedHashMap<Item,Long>();var layers=new LinkedHashMap<Integer,Integer>();var palette=new IdentityHashMap<BlockState,long[]>();long targets=0;
        for(var entry:selected){
            estimates.get(entry).missing.forEach((state,n)->palette.computeIfAbsent(state,k->new long[1])[0]+=n[0]);
            targets+=zoneTargets(entry.layer(),entry.zone());layers.merge(entry.layer(),1,Integer::sum);
        }
        palette.forEach((state,total)->addOfflineDemand(demand,state,total[0]));
        var heights=layers.entrySet().stream().limit(3).map(entry->"Y"+entry.getKey()+"("+entry.getValue()+"区)").toList();
        String units=byLayers?layers.size()+" 层":selected.size()+" 个层区";
        String summary=selected.isEmpty()?"没有剩余待施工层区":"接下来 "+units+" · "+String.join("、",heights)
            +(layers.size()>3?" 等 "+layers.size()+" 层":"")+" · 共 "+String.format(Locale.ROOT,"%,d",targets)+" 格";
        String startZone="";
        if(!selected.isEmpty()){
            var first=selected.getFirst();
            var order=saved!=null && first.layer()==saved.layer() && !saved.indexPending()
                ?saved.order():BuildZoneGrid.orderForLayer(near,zonesAt(first.layer()));
            startZone=byLayers?"Y"+first.layer()+(layers.size()>1?"–Y"+selected.getLast().layer():"")+" · "+layers.size()+" 层"
                :"起始 Y"+first.layer()+" 第 "+(order.indexOf(first.zone())+1)+"/"+order.size()+" 区 ("+first.zone().key()+")";
        }
        return new MaterialSlice(Map.copyOf(demand),targets,selected.size(),pending,startZone,summary);
    }

    private void indexZones(){
        boolean indexed=zoneIndex.tick((position,zone,state)->{
            int y=position.getY();
            if(counts.add(y,zone))unverifiedZones++;
            targetCells++;
            var estimate=estimates.computeIfAbsent(new LayerZone(y,zone),k->new ZoneEstimate());
            if(!loaded(position))estimate.unseen++;
            else{
                var actual=world.getBlockState(position);
                boolean matched=matchesAt(position,state,actual);
                if(matched || state.is(actual.getBlock()))highestPlaced=Math.max(highestPlaced,y);
                if(matched){estimate.matched++;return;}
            }
            estimate.missing.computeIfAbsent(state,k->new long[1])[0]++;
        },materialEdit);
        visited=zoneIndex.visited;
        if(!indexed)return;
        checkOtherBounds(otherBounds());
        materialScope(null,false);
        route=zoningSummary();done=true;
    }
    // A saved frontier is authoritative. Never extrapolate a high start across unseen chunks.
    void materialScope(BuildZoneCheckpoint saved,boolean repair){
        int start=saved==null?scopeStart():saved.start(this);
        boolean resume=saved!=null&&!saved.indexPending();
        materialStart=resume?saved.layer():start;
        if(!resume && !repair && firstWorkY==Integer.MIN_VALUE && highestPlaced>start
                && estimates.values().stream().noneMatch(e->e.unseen>0)
                && placement.getTouchedChunks().stream().allMatch(c->world.getChunkSource().hasChunk(c.x(),c.z())))materialStart=highestPlaced;
        long remaining=targetsFrom(start)-(resume?saved.verified():0);
        unseenCells=unseenZones=0;
        var palette=new IdentityHashMap<BlockState,long[]>();
        for(var entry:estimates.entrySet()){
            var key=entry.getKey();var estimate=entry.getValue();
            if(key.layer()<start || resume && (key.layer()<saved.layer() || key.layer()==saved.layer()&&saved.completed().contains(key.zone())))continue;
            remaining-=estimate.matched;
            if(estimate.unseen>0){unseenCells+=estimate.unseen;unseenZones++;}
            if(key.layer()>=materialStart)estimate.missing.forEach((state,n)->palette.computeIfAbsent(state,k->new long[1])[0]+=n[0]);
        }
        knownRemaining=remaining-unseenCells;
        offlineDemand=new LinkedHashMap<>();
        palette.forEach((state,count)->addOfflineDemand(offlineDemand,state,count[0]));
        buildItems.addAll(offlineDemand.keySet());
    }
    long retainBelow(int height,GhastDeferredWork deferred){
        long verified=0;
        for(var entry:estimates.entrySet()){
            var key=entry.getKey();if(key.layer()>=height)continue;
            int count=zoneTargets(key.layer(),key.zone());
            if(entry.getValue().matched!=count)zoneIndex.visitLayer(key.layer(),key.zone(),false,(p,z,wanted)->{
                if(!matchesAt(p,wanted,world.getBlockState(p)))
                    deferred.defer(p,wanted.toString(),"重新核对发现已越过楼层的缺块，保留遗留记录",true);
            });
            verified+=count-deferred.retainedIn(key.layer(),key.zone());
        }
        deferred.completed(height-1);
        return verified;
    }
    void addZoneDemand(Map<Item,Long> demand,int height,ZoneId zone,ZonePass pass){
        var palette=new IdentityHashMap<BlockState,long[]>();
        zoneIndex.visitLayer(height,zone,pass==ZonePass.SEAM,(p,z,state)->{
            if(!loaded(p)||!matchesAt(p,state,world.getBlockState(p)))
                palette.computeIfAbsent(state,key->new long[1])[0]++;
        });
        palette.forEach((state,count)->addOfflineDemand(demand,state,count[0]));
    }
    private void addOfflineDemand(Map<Item,Long> demand,BlockState state,long count){
        if(GhastPlacement.secondary(state))return;
        var materials=placementCosts(state);
        if(materials.isEmpty())return;
        for(var stack:materials)demand.merge(stack.getItem(),count*stack.getCount(),Long::sum);
        GhastBuildTools.consumables(state,Blocks.AIR.defaultBlockState(),(item,n)->{
            long included=materials.stream().filter(stack->stack.is(item)).mapToLong(ItemStack::getCount).sum();
            if(n>included)demand.merge(item,count*(n-included),Long::sum);
        });
    }
    String zoningSummary(){
        return "分区施工模式 · 起始 Y"+materialStart+(zonesAt(materialStart).stream().anyMatch(this::chunksReady)?" · 当前已就绪首区":" · 首区待到场核对")+" · 已知剩余 "+knownRemaining+" 格"
            +(unseenCells==0?" · 已加载全范围":" · 待核对 "+unseenZones+" 层区，按 "+unseenCells+" 格估算");
    }
    boolean chunksReady(ZoneId zone){
        for(int chunkZ=zone.minChunkZ()-1;chunkZ<=zone.maxChunkZ()+1;chunkZ++)
            for(int chunkX=zone.minChunkX()-1;chunkX<=zone.maxChunkX()+1;chunkX++)
                if(!world.getChunkSource().hasChunk(chunkX,chunkZ))return false;
        return true;
    }
    void clearZone(){
        focusedZone=null;targets.clear();sourceChunks.clear();tallByLayer.clear();manualTargets.clear();obstructed.clear();buildItems.clear();layers.clear();deferredCosts.clear();
        observedStates=null;cachedCosts=null;zoneSelected=0;zoneSeam=false;missing=wrongState=unknownCost=0;
    }
    void focusZone(ZoneId zone){targetWorld.focusZone(zone);}
    public ZoneScan scanZone(int layerY,ZoneId zone){return scanZone(layerY,zone,ZonePass.ALL,pos->true);}
    ZoneScan scanZone(int layerY,ZoneId zone,ZonePass pass,java.util.function.Predicate<BlockPos> retry){
        if(!chunksReady(zone))return ZoneScan.WAITING_CHUNKS;
        clearZone();focusZone(zone);focusedZone=zone;
        var pos=new BlockPos.MutableBlockPos();
        for(int blockZ=zone.minZ();blockZ<=zone.maxZ();blockZ++)for(int blockX=zone.minX();blockX<=zone.maxX();blockX++){
            pos.set(blockX,layerY,blockZ);
            if(pass==ZonePass.RETRY && !retry.test(pos))continue;
            var wanted=projected.getBlockState(pos);
            if(wanted.isAir() || !contains(pos))continue;
            if(pass==ZonePass.WORK || pass==ZonePass.SEAM){
                boolean seam=seamDependency(zone,pos,wanted);
                if(pass==ZonePass.WORK && seam){zoneSeam=true;continue;}
                if(pass==ZonePass.SEAM && !seam)continue;
            }
            zoneSelected++;
            var cell=pos.immutable();sourceChunks.computeIfAbsent(chunkKey(blockX>>4,blockZ>>4),key->new ArrayList<>()).add(cell);
            inspectLoaded(cell,wanted);
        }
        return ZoneScan.READY;
    }
    private boolean seamDependency(ZoneId zone,BlockPos pos,BlockState wanted){
        boolean bedHead=wanted.hasProperty(BedBlock.PART) && wanted.getValue(BedBlock.PART)==BedPart.HEAD;
        var support=bedHead?wanted.getValue(BedBlock.FACING).getOpposite():GhastPlacement.support(wanted);
        if(support==null || !support.getAxis().isHorizontal())return false;
        var neighbor=pos.relative(support);
        return !zone.contains(neighbor) && contains(neighbor) && !projected.getBlockState(neighbor).isAir();
    }
    BlockState zoneNeighbor(BlockPos pos){
        if(focusedZone==null || focusedZone.contains(pos) || !contains(pos))return null;
        var state=projected.getBlockState(pos);return state.isAir()?null:state;
    }
    private void inspectLoaded(BlockPos pos,BlockState wanted){
        var materials=placementCosts(wanted);
        for(var material:materials)if(!material.isEmpty())buildItems.add(material.getItem());
        var actual=world.getBlockState(pos);
        if(cachedCosts==null){cachedCosts=new HashMap<>();observedStates=new HashMap<>();}
        cachedCosts.put(pos.immutable(),Map.of());observedStates.put(pos.immutable(),actual);
        if(blockTop(world,pos,actual)>1 || blockTop(projected,pos,wanted)>1)
            tallByLayer.computeIfAbsent(pos.getY(),k->new LinkedHashSet<>()).add(pos.immutable());
        boolean matched=matchesAt(pos,wanted,actual);
        if(!zoned() && (matched || wanted.is(actual.getBlock())))highestPlaced=Math.max(highestPlaced,pos.getY());
        if (matched){if(requiredEchoes(pos.getX()>>4,pos.getZ()>>4).contains(pos))addTarget(pos,wanted,actual);return;}
        if (wanted.is(Blocks.GRASS_BLOCK) && actual.is(Blocks.DIRT)) {
            var above=pos.above(); var cover=world.getBlockState(above);
            if (cover.canOcclude() && cover.isCollisionShapeFullBlock(world,above)) {
                // Exposed grass covered by an extra block must be revisited after the cover clears.
                if (!projected.getBlockState(above).is(cover.getBlock())) {wrongState++;obstructed.add(pos.immutable());addTarget(pos,wanted,actual);}
                return;
            }
        }
        boolean topUp=wanted.getBlock() instanceof SlabBlock && actual.is(wanted.getBlock())
            && wanted.getValue(SlabBlock.TYPE)==SlabType.DOUBLE && actual.getValue(SlabBlock.TYPE)!=SlabType.DOUBLE;
        if (actual.is(wanted.getBlock()) && !topUp || actual.getBlock() instanceof AbstractCauldronBlock && wanted.getBlock() instanceof AbstractCauldronBlock) {
            wrongState++; addTarget(pos,wanted,actual);
            return;
        }
        missing++;
        if(!addTarget(pos,wanted,actual) || GhastPlacement.secondary(wanted))return;
        boolean known=false;
        for (var material:materials) if (!material.isEmpty()) {
            known=true;
            countMaterial(pos,material,topUp?1L:material.getCount());
        }
        if(!known)unknownCost++;
    }

    private boolean addTarget(BlockPos p,BlockState wanted,BlockState actual) {
        targets.computeIfAbsent(p.getY(), ignored -> new LinkedHashMap<>()).put(p.immutable(),wanted);
        if(manualPlacementReason(p,wanted,actual)!=null){manualTargets.add(p.immutable());return false;}
        GhastBuildTools.consumables(wanted,actual,(item,n)->{
            buildItems.add(item);
            long included=actual.is(wanted.getBlock())?0:costs.getOrDefault(wanted,List.of()).stream().filter(stack->stack.is(item)).mapToLong(ItemStack::getCount).sum();
            if(n>included)countMaterial(p,new ItemStack(item),n-included);
        });
        if(!zoned()){
            if(p.getY()<firstY) { firstY=p.getY(); firstTargets.clear(); }
            if(p.getY()==firstY) firstTargets.add(new LayerRoute.Point(p.getX()+.5,p.getZ()+.5));
        }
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
    public String progress() { if(map!=null)return !done?"正在读取并校验地图画高度场":"地图画 "+map.location()+" · 全图 "+map.total()+" 格";
        if(zoned())return done?"全图 "+targetCells+" 格 · 未完成现场核对 "+unverifiedZones+" 层区":"正在索引分区 · 已读取 "+visited+" 格";
        return done ? "目标 "+targetCells+" 格  ·  缺块 "+missing+"  ·  状态待核 "+wrongState
        : "核算中，已检查 "+visited+" 格"; }
    public String route() { return route; }
    public List<String> batch() { return batch; }
    public String omissions() { return "待勘测或重叠 "+unknown+" 格  ·  用料待核 "+unknownCost+" 格"
        +(unsupportedSource>0?"  ·  原图缺支撑 "+unsupportedSource+" 格":""); }
    public NavigableMap<Integer,Map<BlockPos,BlockState>> targets() { return Collections.unmodifiableNavigableMap(targets); }
    public static boolean needsUpperSpace(BlockState wanted){
        return (wanted.getBlock() instanceof DoorBlock || wanted.getBlock() instanceof DoublePlantBlock)
            && !GhastPlacement.secondary(wanted);
    }
    public static boolean hasSupport(net.minecraft.world.level.LevelReader world,BlockPos pos,BlockState wanted) {
        if(needsUpperSpace(wanted) && !world.getBlockState(pos).is(wanted.getBlock())
                && !world.getBlockState(pos.above()).canBeReplaced())return false;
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
        if(cachedCosts!=null){
            var prior=cachedCosts.get(pos);
            if(prior==null || prior.isEmpty())cachedCosts.put(pos.immutable(),Map.of(material.getItem(),n));
            else{
                var cost=new LinkedHashMap<>(prior);
                cost.merge(material.getItem(),n,Long::sum);
                cachedCosts.put(pos.immutable(),Map.copyOf(cost));
            }
        }
        if(materialLedger!=null&&materialLedger.excluded(pos)){
            if(!materialLedger.failed(pos))deferredCosts.merge(material.getItem(),n,Long::sum);
        }else layers.computeIfAbsent(pos.getY(), ignored->new LinkedHashMap<>()).merge(MinecraftCompat.unitStack(material),n,Long::sum);
    }
    Map<net.minecraft.world.item.Item,Long> previewDemand(){
        if(zoned())return Collections.unmodifiableMap(offlineDemand);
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
            // A filled cauldron has no direct placement item. An existing vessel can still be adjusted in place.
            if(state.getBlock() instanceof AbstractCauldronBlock&&!state.is(Blocks.CAULDRON))return List.of();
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
        if(GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.CONTEXT){
            if(wanted.getBlock() instanceof FenceGateBlock)return "栅栏门受红石控制，需断电后调整朝向";
            if(wanted.getBlock() instanceof ComposterBlock)return "堆肥桶需要指定投入物或等待熟成，保留现有内容";
            if(wanted.getBlock() instanceof AbstractCauldronBlock)return "炼药锅需要更换内容物或等待自然积雪，保留现有内容";
            if(GhastBlockInteraction.multiface(wanted))return "无法单独移除多余附着面，保留现有方块";
        }
        return !GhastPlacement.secondary(wanted) && placementCosts(wanted).isEmpty() && !GhastBuildTools.toggleOnly(wanted,actual) && GhastBuildTools.adjustmentItem(wanted,actual)==null
            ?NO_PLACEMENT_ITEM:null;
    }
    long unsupportedEntities(int fromY){
        if(map!=null || placement==null || placement.ignoreEntities())return 0;
        long count=0;
        for(var entry:placement.getEnabledRelativeSubRegionPlacements().entrySet()){
            var region=entry.getValue();var entities=placement.getSchematic().getEntityListForRegion(entry.getKey());
            if(region.ignoreEntities() || entities==null || entities.isEmpty())continue;
            int base=placement.getOrigin().getY()+region.getPos().getY();
            count+=entities.stream().filter(entity->base+entity.posVec().y()>=fromY).count();
        }
        return count;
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
