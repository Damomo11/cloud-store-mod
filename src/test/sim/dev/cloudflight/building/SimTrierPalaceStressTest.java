package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;
import dev.cloudflight.building.BuildZoneGrid.ZoneId;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class SimTrierPalaceStressTest {
    private static final String FIRST="特里尔宫殿-第1部分-Z0-321.litematic",SECOND="特里尔宫殿-第2部分-Z322-642.litematic";
    private record Half(String name,SchematicPlacement placement,Map<String,AABB> boxes,AABB bounds){}
    private record Scan(int y,ZoneId zone){}
    private static Half load(Path directory,String file,int startZ,int expectedDepth){
        var schematic=Objects.requireNonNull(LitematicaSchematic.createFromFile(directory,file),file);
        var initial=SchematicPlacement.createTemporary(schematic,new BlockPos(0,64,0));
        var raw=new BuildZoneGrid(List.copyOf(GhastProjectionPlan.bounds(initial).values()),chunk->true).bounds();
        check(raw.getZsize()==expectedDepth,"unexpected split depth: "+raw);
        var offset=new BlockPos(0,64,startZ-(int)raw.minZ);
        var selected=SchematicPlacement.createTemporary(schematic,offset);
        var boxes=GhastProjectionPlan.bounds(selected);
        var grid=new BuildZoneGrid(List.copyOf(boxes.values()),chunk->true);
        check(grid.zoned() && grid.bounds().minZ==startZ && grid.bounds().maxZ==startZ+expectedDepth,"split offset applied incorrectly");
        System.out.println("TRIER geometry "+file+" subRegionOffsets="+schematic.getAreaPositions()+" sizes="+schematic.getAreaSizes()+" origin="+offset+" bounds="+grid.bounds());
        return new Half(file.replace(".litematic",""),selected,boxes,grid.bounds());
    }
    static void run(Path directory)throws Exception{
        reset(new Vec3(0,66,0));viewRadius=-1;
        var first=load(directory,FIRST,0,322);var second=load(directory,SECOND,322,321);
        BuildZoneGrid.requireDisjoint(first.boxes.values(),named(second));
        BuildZoneGrid.requireDisjoint(second.boxes.values(),named(first));
        System.out.println("TRIER 双半幅包围盒重叠=0");
        String wholeName="特里尔宫殿";
        if(Files.isRegularFile(directory.resolve(wholeName+".litematic"))){
            var original=load(directory,wholeName+".litematic",0,643);
            var whole=original.placement;
            for(var half:List.of(first,second)){
                try{BuildZoneGrid.requireDisjoint(half.boxes.values(),GhastProjectionPlan.bounds(whole).values().stream().map(box->new BuildZoneGrid.NamedBounds(wholeName,box)).toList());
                    throw new AssertionError("完整投影未拦截");}
                catch(IllegalStateException overlap){check(overlap.getMessage().contains("《特里尔宫殿》"),overlap.toString());}
            }
            System.out.println("TRIER 同时启用《特里尔宫殿》：两个半幅均拦截");
            audit(original,2_346_628);
        }else System.out.println("TRIER 完整投影文件不存在，跳过整图重叠测试");
        long firstCount=audit(first,1_188_892),secondCount=audit(second,1_157_736);
        check(firstCount+secondCount==2_346_628,"invalid combined target count");
        System.out.println("TRIER_STRESS_OK 合计="+(firstCount+secondCount)+" 格，零重复、零漏计");
    }
    private static List<BuildZoneGrid.NamedBounds> named(Half half){
        return half.boxes.values().stream().map(box->new BuildZoneGrid.NamedBounds(half.name,box)).toList();
    }
    private static long audit(Half half,int expected){
        placement=half.placement;
        var plan=new GhastProjectionPlan();
        var index=new BuildZoneIndex(placement,half.boxes);
        var counts=new HashMap<Scan,Integer>();var states=new IdentityHashMap<BlockState,Long>();
        int width=(int)half.bounds.getXsize(), depth=(int)half.bounds.getZsize(), height=(int)half.bounds.getYsize();
        var seen=new BitSet(Math.multiplyExact(Math.multiplyExact(width,depth),height));
        long start=System.nanoTime();
        while(!index.tick((pos,zone,state)->{
            int x=pos.getX(),y=pos.getY(),z=pos.getZ();
            check(half.bounds.contains(x,y,z) && zone.zx()==Math.floorDiv(x,64) && zone.zz()==Math.floorDiv(z,64),"indexed cell outside assigned zone");
            int key=((y-(int)half.bounds.minY)*depth+z-(int)half.bounds.minZ)*width+x-(int)half.bounds.minX;
            check(!seen.get(key),"duplicate indexed position");seen.set(key);
            counts.merge(new Scan(y,zone),1,Integer::sum);states.merge(state,1L,Long::sum);
        })){}
        double indexMs=(System.nanoTime()-start)/1e6;
        check(seen.cardinality()==expected,"real palette block count expected="+expected+" actual="+seen.cardinality());
        start=System.nanoTime();while(!plan.done())plan.tick();double planIndexMs=(System.nanoTime()-start)/1e6;
        check(plan.totalTargets()==expected && plan.unverifiedZones()==counts.size(),"plan index disagrees with reference counts");
        counts.forEach((scan,count)->check(plan.zoneTargets(scan.y,scan.zone)==count,"layer/zone count differs"));

        if(expected==2_346_628){
            // The fixture starts at Y64. Relative heights 12 and 13 are the two continuation floors.
            int y=plan.minY()+12;
            var one=plan.materialSlice(1,y,null,true);var two=plan.materialSlice(2,y,null,true);
            long first=plan.targetsFrom(y)-plan.targetsFrom(y+1);
            check(one.selectedZones()==plan.zonesAt(y).size() && one.scopedTargets()==first && !one.demand().isEmpty()
                && two.scopedTargets()==plan.targetsFrom(y)-plan.targetsFrom(y+2),"whole projection lost a floor");
            var order=BuildZoneGrid.orderForLayer(new ZoneId(0,0),plan.zonesAt(y));
            var completed=new HashSet<>(order.subList(0,order.size()/2));
            long verified=completed.stream().mapToLong(z->plan.zoneTargets(y,z)).sum();
            var saved=new BuildZoneCheckpoint(y,GhastProjectionPlan.ZonePass.WORK,null,completed,Set.of(),order,Set.of(),verified,
                plan.unverifiedFrom(y,completed),y,false);
            var remainder=plan.materialSlice(1,y,saved,true);
            check(remainder.scopedTargets()==first-verified && remainder.selectedZones()==order.size()-completed.size(),
                "whole projection resumed with already checked zones or leaked into the next floor");
            System.out.printf("TRIER_WHOLE_OK first=%d zones=%d two=%d remaining=%d%n",first,one.selectedZones(),two.scopedTargets(),remainder.scopedTargets());
        }

        var summary=new TreeMap<String,Long>();var palette=new TreeMap<String,Long>();
        states.forEach((state,count)->{
            var reason=plan.manualPlacementReason(BlockPos.ZERO,state,Blocks.AIR.defaultBlockState());
            if(state.is(Blocks.WATER))summary.merge("独立水",count,Long::sum);
            if(state.is(Blocks.LAVA))summary.merge("独立岩浆",count,Long::sum);
            if(state.hasProperty(BlockStateProperties.WATERLOGGED)&&state.getValue(BlockStateProperties.WATERLOGGED))summary.merge("含水方块（独立于遗留）",count,Long::sum);
            if(reason==null)return;
            summary.merge(GhastDeferredWork.Category.of(reason).label,count,Long::sum);
            summary.merge(state.getBlock() instanceof FlowerPotBlock?"组合盆栽":state.is(Blocks.WATER)||state.is(Blocks.LAVA)?"独立流体遗留":"其他特殊上下文遗留",count,Long::sum);
            palette.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),count,Long::sum);
        });
        for(String key:List.of("独立水","独立岩浆","组合盆栽","其他特殊上下文遗留"))summary.putIfAbsent(key,0L);
        var entities=new TreeMap<String,Long>();
        for(var name:half.boxes.keySet()){
            var listed=placement.getSchematic().getEntityListForRegion(name);
            if(listed!=null)for(var entity:listed)entities.merge(entity.nbt().getString("id"),1L,Long::sum);
        }
        System.out.println("TRIER "+half.name+" 调色板状态="+states.size()+" 分类="+summary+" 人工放置="+palette+" 不支持实体="+entities);

        var densest=new HashMap<ZoneId,Scan>();
        counts.keySet().forEach(scan->densest.merge(scan.zone,scan,(old,current)->counts.get(current)>counts.get(old) || counts.get(current).equals(counts.get(old))&&current.y<old.y?current:old));
        var zones=densest.keySet();int minX=zones.stream().mapToInt(ZoneId::zx).min().orElseThrow(),maxX=zones.stream().mapToInt(ZoneId::zx).max().orElseThrow();
        int minZ=zones.stream().mapToInt(ZoneId::zz).min().orElseThrow(),maxZ=zones.stream().mapToInt(ZoneId::zz).max().orElseThrow();
        var samples=new LinkedHashSet<Scan>();
        for(var aim:List.of(new ZoneId(minX,minZ),new ZoneId(maxX,maxZ),new ZoneId((minX+maxX)/2,(minZ+maxZ)/2),
                new ZoneId((minX+maxX)/2,4),new ZoneId((minX+maxX)/2,5),new ZoneId((minX+maxX)/2,6),new ZoneId(maxX,minZ),new ZoneId(minX,maxZ))){
            var nearest=zones.stream().min(Comparator.<ZoneId>comparingInt(zone->Math.abs(zone.zx()-aim.zx())+Math.abs(zone.zz()-aim.zz()))
                .thenComparingInt(ZoneId::zx).thenComparingInt(ZoneId::zz)).orElseThrow();samples.add(densest.get(nearest));
        }
        int peak=0;long focusNanos=0,scanNanos=0,maxNanos=0,combinedMax=0;int measured=0;var retained=plan.projectedWorld().getChunkSource();
        for(int round=0;round<4;round++)for(var sample:samples){
            long focusStart=System.nanoTime();plan.focusZone(sample.zone);start=System.nanoTime();
            check(plan.scanZone(sample.y,sample.zone)==GhastProjectionPlan.ZoneScan.READY,"offline zone must be available");
            var missing=plan.targets().getOrDefault(sample.y,Map.of());
            var center=new LayerRoute.Point(sample.zone.minX()+32,sample.zone.minZ()+32);
            var route=new LayerWorkRoute(missing.keySet(),center,5.0);
            check(!route.batches.isEmpty(),"expected a route for the nonempty sample");
            long elapsed=System.nanoTime()-start;int loaded=retained.getLoadedChunksCount();peak=Math.max(peak,loaded);
            var expectedChunks=BuildZoneGrid.contextChunks(sample.zone).stream().map(net.minecraft.world.level.ChunkPos::pack).collect(java.util.stream.Collectors.toSet());
            check(loaded<=36 && expectedChunks.containsAll(retained.getLoadedKeySet()),"sliding window retained stale chunks");
            check(missing.size()==counts.get(sample),"scan omitted indexed positions: "+sample);
            if(round>0){
                measured++;focusNanos+=start-focusStart;scanNanos+=elapsed;maxNanos=Math.max(maxNanos,elapsed);
                combinedMax=Math.max(combinedMax,start-focusStart+elapsed);
            }
        }
        double average=scanNanos/1e6/measured;
        System.out.printf(Locale.ROOT,"TRIER %s 方块=%d 分区=%d 层区=%d 索引=%.2fms 规划索引(含首区)=%.2fms 峰值区块=%d 样本=%s 测量=%d 扫描+规划平均=%.3fms 最大=%.3fms 冷切区加载平均=%.3fms 合计平均=%.3fms 合计最大=%.3fms%n",
            half.name,expected,zones.size(),counts.size(),indexMs,planIndexMs,peak,samples,measured,average,maxNanos/1e6,focusNanos/1e6/measured,
            (focusNanos+scanNanos)/1e6/measured,combinedMax/1e6);
        check(average<20,"mean real zone scan+route >=20ms: "+average);
        return expected;
    }
}
