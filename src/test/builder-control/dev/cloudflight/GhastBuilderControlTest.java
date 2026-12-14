package dev.cloudflight;

import dev.cloudflight.building.*;
import dev.cloudflight.building.GhastBuildMachine.State;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.*;

/** Actual coordinator methods and vanilla block reads; input, delivery and packet arrival are isolated. */
public final class GhastBuilderControlTest {
    static sun.misc.Unsafe memory;
    static Minecraft client;
    static RegistryAccess registries;
    static HappyGhast mount;
    static Map<BlockPos,BlockState> blocks;
    static GhastBuildJournal journal;
    static final UUID mountId=UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final GhastEquipment gear=new GhastEquipment(mountId,true,false,true,true,"fixture driver");
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static Field field(Class<?> type,String key)throws Exception{
        for(Class<?> t=type;t!=null;t=t.getSuperclass())try{var f=t.getDeclaredField(key);f.setAccessible(true);return f;}catch(NoSuchFieldException ignored){}
        throw new NoSuchFieldException(key);
    }
    static Object get(Object owner,String key)throws Exception{
        Object target=fieldOwner(owner,key);return field(target.getClass(),key).get(target);
    }
    static Object fieldOwner(Object owner,String key)throws Exception{
        try{field(owner.getClass(),key);return owner;}catch(NoSuchFieldException absent){
            if(owner instanceof GhastBuilder)for(String part:List.of("motion","stock","cells")){
                var target=field(owner.getClass(),part).get(owner);
                try{field(target.getClass(),key);return target;}catch(NoSuchFieldException ignored){}
            }
            throw absent;
        }
    }
    static void set(Object owner,String key,Object value)throws Exception{
        Object target=fieldOwner(owner,key);field(target.getClass(),key).set(target,value);
    }
    static Object call(Object owner,String name,Object... args)throws Exception{
        var parts=new ArrayList<Object>();parts.add(owner);
        if(owner instanceof GhastBuilder)for(String part:List.of("motion","stock","reconciler"))parts.add(get(owner,part));
        for(var part:parts){var found=Arrays.stream(part.getClass().getDeclaredMethods()).filter(m->m.getName().equals(name)&&m.getParameterCount()==args.length).findFirst();
            if(found.isEmpty())continue;var method=found.get();method.setAccessible(true);owner=part;
        try{return method.invoke(owner,args);}catch(InvocationTargetException e){if(e.getCause() instanceof Exception cause)throw cause;throw (Error)e.getCause();}
        }throw new NoSuchMethodException(name);
    }
    static State state(GhastBuilder run)throws Exception{return ((GhastBuildMachine)get(run,"machine")).state();}
    @SuppressWarnings("unchecked")static Map<BlockPos,BlockState> current(GhastBuilder run)throws Exception{return (Map<BlockPos,BlockState>)get(run,"current");}
    @SuppressWarnings("unchecked")static NavigableMap<Integer,Map<BlockPos,BlockState>> targets(GhastBuilder run)throws Exception{return (NavigableMap<Integer,Map<BlockPos,BlockState>>)get(run,"targets");}
    @SuppressWarnings("unchecked")static Map<BlockPos,BlockState> echoes(GhastBuilder run)throws Exception{return (Map<BlockPos,BlockState>)get(run,"echoed");}
    static GhastDeferredWork ledger(GhastBuilder run)throws Exception{return (GhastDeferredWork)get(run,"deferred");}
    static void move(Vec3 foot)throws Exception{
        set(mount,"position",foot);set(client.player,"position",foot.add(0,.8,0));
        mount.setBoundingBox(new AABB(foot.x-.7,foot.y,foot.z-.7,foot.x+.7,foot.y+1.4,foot.z+.7));
        client.player.setBoundingBox(new AABB(foot.x-.3,foot.y+.8,foot.z-.3,foot.x+.3,foot.y+2.6,foot.z+.3));
    }
    static GhastBuilder run(Map<BlockPos,BlockState> wanted,boolean retry,State phase)throws Exception{
        var constructor=GhastBuilder.class.getDeclaredConstructor();constructor.setAccessible(true);var run=constructor.newInstance();
        var plan=(GhastProjectionPlan)memory.allocateInstance(GhastProjectionPlan.class);set(plan,"world",client.level);set(plan,"done",true);set(plan,"others",List.of());set(plan,"tallByLayer",new HashMap<>());set(plan,"targets",new TreeMap<Integer,Map<BlockPos,BlockState>>());set(plan,"obstructed",new HashSet<>());
        set(plan,"costs",new IdentityHashMap<>());
        set(plan,"manualTargets",new LinkedHashSet<>());
        set(plan,"buildItems",new LinkedHashSet<>(wanted.values().stream().map(s->s.getBlock().asItem()).toList()));
        var box=new AABB(-80000,200,-39000,1001,261,1001);
        var grid=new BuildZoneGrid(List.of(box),chunk->true);set(grid,"zoned",false);
        set(plan,"boxes",List.of(box));set(plan,"grid",grid);
        set(run,"journal",journal);set(run,"plan",plan);set(run,"printer",new GhastPrinter());set(run,"mountId",mountId);
        int y=wanted.keySet().iterator().next().getY();set(run,"layer",retry?y+1:y);set(run,"workY",y+1.8+(retry?1:0));
        set(run,"retryingLayer",retry);set(run,"layerStarted",!retry);set(run,"continuous",true);set(run,"routeRound",3);set(run,"totalTargets",(long)wanted.size());
        set(run,"layerMaterialsChecked",true);
        set(run,"current",new LinkedHashMap<>(wanted));
        @SuppressWarnings("unchecked")var work=(Map<BlockPos,GhastWorkMaterials.Requirement>)get(run,"workMaterials");
        for(var e:wanted.entrySet()){
            ((NavigableMap<Integer,Map<BlockPos,BlockState>>)get(plan,"targets")).computeIfAbsent(e.getKey().getY(),k->new LinkedHashMap<>()).put(e.getKey(),e.getValue());
            targets(run).computeIfAbsent(e.getKey().getY(),k->new LinkedHashMap<>()).put(e.getKey(),e.getValue());
            work.put(e.getKey(),GhastWorkMaterials.observe(blocks.getOrDefault(e.getKey(),Blocks.AIR.defaultBlockState()),new Item[]{e.getValue().getBlock().asItem()}));
        }
        var machine=(GhastBuildMachine)get(run,"machine");
        for(var s:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE))machine.move(s,false,"fixture start",java.time.Instant.now(),System.nanoTime());
        if(phase!=State.CHOOSE){machine.move(State.ARM,false,"fixture arm",java.time.Instant.now(),System.nanoTime());if(phase!=State.ARM)machine.move(phase,false,"fixture phase",java.time.Instant.now(),System.nanoTime());}
        return run;
    }
    static void acknowledged(GhastBuilder run,BlockPos p)throws Exception{var wanted=current(run).get(p);blocks.put(p,wanted);echoes(run).put(p,wanted);}
    static void stock(Item... items){var map=new LinkedHashMap<Item,Long>();for(var item:items)map.put(item,64L);GhastInventory.have=map;}
    static void boot()throws Exception{
        registries=SimVanillaData.load();
        var uf=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");uf.setAccessible(true);memory=(sun.misc.Unsafe)uf.get(null);
        client=(Minecraft)memory.allocateInstance(Minecraft.class);field(Minecraft.class,"instance").set(null,client);
        var world=GhastPlacementTest.class.getDeclaredMethod("world");world.setAccessible(true);client.level=(net.minecraft.client.multiplayer.ClientLevel)world.invoke(null);
        blocks=(Map<BlockPos,BlockState>)field(GhastPlacementTest.class,"cells").get(null);
        client.player=(LocalPlayer)memory.allocateInstance(LocalPlayer.class);client.player.input=new net.minecraft.client.player.ClientInput();set(client.player,"eyeHeight",1.62f);
        set(client.player,"level",client.level);
        var equipment=new EntityEquipment();set(client.player,"equipment",equipment);set(client.player,"inventory",new net.minecraft.world.entity.player.Inventory(client.player,equipment));
        set(client.player,"attributes",new AttributeMap(Player.createAttributes().build()));client.player.getAttribute(Attributes.BLOCK_INTERACTION_RANGE).setBaseValue(6.5);
        mount=(HappyGhast)memory.allocateInstance(HappyGhast.class);set(mount,"uuid",mountId);set(mount,"deltaMovement",Vec3.ZERO);set(client.player,"vehicle",mount);move(new Vec3(0,241.8,0));
        journal=new GhastBuildJournal(Files.createTempDirectory("builder-control-"));
        field(BuildProjects.class,"data").set(null,new BuildProjectData(Files.createTempDirectory("builder-projects-").resolve("projects.json")));
        check(field(GhastBuilder.class,"instance").get(null)==null,"test installed a live controller");
    }
    @SuppressWarnings("unchecked")
    static void blockedOrigins()throws Exception{
        var a=new BlockPos(1,240,0);var b=a.east();var stone=Blocks.STONE.defaultBlockState();
        blocks.clear();blocks.put(a.below(),stone);blocks.put(b.below(),stone);stock(Items.STONE);
        var origin=mount.position();
        for(boolean moved:List.of(false,true)){
            var r=run(Map.of(a,stone,b,stone),true,State.ARM);
            var held=(Map<BlockPos,Vec3>)get(r,"blockedStarts");
            for(var p:List.of(a,b)){ledger(r).defer(p,stone.toString(),"cached",false);held.put(p,origin);}
            ledger(r).completed(241);ledger(r).beginRetry();
            if(moved)move(origin.add(-2,0,0));
            call(r,"nextStop");
            if(moved)check(state(r)==State.FLY&&get(r,"repairTarget")!=null&&ledger(r).failures()==0,"new origin did not reopen the held targets");
            else check(current(r).isEmpty()&&ledger(r).entries().stream().allMatch(e->e.state().equals("unverified")),"blocked origin condemned individually untested targets");
        }
        move(origin);
    }
    public static void main(String[] args)throws Exception{
        boot();var p=new BlockPos(0,240,0);var stone=Blocks.STONE.defaultBlockState();
        GhastFaultControlTest.runAll();
        blockedOrigins();
        cathedralDeparture();
        restoreCathedralLayer();
        realtimeRoute();
        mixedBatchShortage();
        routeBatches();
        waypointSpeed();
        nearbyWorkSpeed();
        coastRepair();
        clusteredRepair();
        emptyBagFlight();
        cornerSpeed();
        waypointPreview();
        materialProgress();
        materialQueueHandoff();
        cachedRetryMaterials();
        // Every route exit must return through a legal state, regardless of how that route started.
        for(var from:List.of(State.FLY,State.CRUISE,State.PRINT,State.ARM))for(int round:new int[]{1,3}){
            blocks.clear();stock(Items.STONE);var r=run(Map.of(p,stone),false,from);set(r,"routeRound",round);call(r,"nextStop");
            check(state(r)==State.CHOOSE&&current(r).size()==1&&ledger(r).entries().isEmpty(),"route exhaustion archived unattempted same-layer work from "+from);
            check((boolean)get(r,"finishingLayer")== (round==3),"normal bulk passes did not lead to same-layer individual work");call(r,"choose");check(state(r)==State.ARM,"same-layer remainder could not return to work");
        }
        for(boolean predicted:new boolean[]{false,true}){
            blocks.clear();if(predicted)blocks.put(p,stone);GhastInventory.have=Map.of();var r=run(Map.of(p,stone),true,State.FLY);call(r,"nextStop");
            check(state(r)==(predicted?State.CONFIRM:State.CHOOSE)&&ledger(r).failures()==0&&get(r,"supply")==null,"retry material/echo exit lost work or replaced an order");
        }
        blocks.clear();stock(Items.STONE);var slab=p.east();
        var refill=run(Map.of(p,stone,slab,Blocks.SANDSTONE_SLAB.defaultBlockState()),false,State.CRUISE);call(refill,"nextStop");
        check(state(refill)==State.CHOOSE&&(boolean)get(refill,"routeRefill")&&ledger(refill).entries().isEmpty(),"one carried material hid another missing material");call(refill,"choose");
        check(state(refill)==State.BACK&&current(refill).size()==2&&get(refill,"supply")==null,"same-layer refill bypassed the original back/receipt flow");

        blocks.clear();stock(Items.STONE,Items.DARK_OAK_BUTTON);var button=p.north();
        var buttonState=Blocks.DARK_OAK_BUTTON.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE,AttachFace.WALL).setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH);
        var support=run(Map.of(p,stone,button,buttonState),false,State.CHOOSE);call(support,"choose");
        check(state(support)==State.ARM&&current(support).containsKey(button)&&ledger(support).entries().isEmpty(),"same-layer button was postponed before its own wall was built");
        acknowledged(support,p);call(support,"prune");call(support,"transition","choose","same-layer support arrived");call(support,"choose");
        check(state(support)==State.ARM&&(boolean)call(support,"placeable",button,buttonState)&&ledger(support).entries().isEmpty(),"newly supported same-layer attachment was not retained for normal work");

        // Captured Y264 stop: eight unsupported floor buttons must defer, advance and retry only once.
        for(int gap:new int[]{1,2}){
            blocks.clear();stock(Items.STONE,Items.POLISHED_BLACKSTONE_BUTTON);move(new Vec3(-79030,265.8,-37810));
            var buttons=new LinkedHashMap<BlockPos,BlockState>();
            var floorButton=Blocks.POLISHED_BLACKSTONE_BUTTON.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE,AttachFace.FLOOR);
            for(int x:new int[]{-79035,-79025})for(int z:new int[]{-37828,-37818,-37802,-37792})buttons.put(new BlockPos(x,264,z),floorButton);
            var remainder=run(buttons,false,State.CHOOSE);var upper=new BlockPos(-79030,264+gap,-37810);
            targets(remainder).put(upper.getY(),new LinkedHashMap<>(Map.of(upper,stone)));
            set(get(remainder,"plan"),"buildItems",new LinkedHashSet<>(List.of(Items.STONE,Items.POLISHED_BLACKSTONE_BUTTON)));
            call(remainder,"choose");
            check(state(remainder)==State.CHOOSE&&current(remainder).isEmpty()&&ledger(remainder).entries().size()==8&&ledger(remainder).failures()==0,
                "unsupported floor buttons stopped planning or were discarded instead of cached");
            int steps=0;while(state(remainder)==State.CHOOSE&&steps++<6)call(remainder,"choose");
            check(state(remainder)==State.ARM&&(int)get(remainder,"layer")==upper.getY(),"cached floor buttons or an empty height caused an endless replan");
            if(gap==1){
                check(ledger(remainder).failures()==0,"floor buttons were retried before their upper layer completed");
                acknowledged(remainder,upper);call(remainder,"transition","choose","upper layer confirmed");
                call(remainder,"choose");
                check(state(remainder)==State.CHOOSE&&ledger(remainder).failures()==8,"an unsupported upper-layer retry could not archive its final outcome");
                call(remainder,"choose");check(state(remainder)==State.VERIFY,"completed retry did not leave planning after its single attempt");
            }else check(ledger(remainder).failures()==8,"an empty upper height did not complete the one-shot retry");
        }
        blocks.clear();stock(Items.STONE);var gone=new BlockPos(0,264,0);var next=new BlockPos(0,266,0);
        var completedCache=run(Map.of(next,stone),false,State.CHOOSE);set(completedCache,"current",new LinkedHashMap<BlockPos,BlockState>());
        set(completedCache,"layer",265);set(completedCache,"layerStarted",false);ledger(completedCache).completed(265);
        ledger(completedCache).defer(gone,stone.toString(),"cached target already absent from the refreshed work list",false);
        call(completedCache,"choose");check(state(completedCache)==State.CHOOSE&&current(completedCache).isEmpty(),"an already resolved retry could not remain in planning");
        call(completedCache,"choose");check(state(completedCache)==State.ARM&&(int)get(completedCache,"layer")==266,"an empty resolved retry prevented upper-layer work");
        System.out.println("Passed captured Y264 unsupported-button replan: eight cached targets, next-layer work, empty heights, single retry and resolved-cache continuation");

        // Captured Y285 loop: four unsupported buttons with eight already in the backpack.
        for(boolean carried:new boolean[]{false,true})for(boolean atSupply:new boolean[]{false,true}){
            blocks.clear();move(new Vec3(-78963.9,286.8,-37800.9));
            GhastInventory.have=carried?Map.of(Items.POLISHED_BLACKSTONE_BUTTON,8L,Items.STONE,64L):Map.of(Items.STONE,64L);
            var buttons=new LinkedHashMap<BlockPos,BlockState>();
            var floor=Blocks.POLISHED_BLACKSTONE_BUTTON.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE,AttachFace.FLOOR);
            for(int x:new int[]{-78970,-78954})for(int z:new int[]{-37818,-37802}){
                var pos=new BlockPos(x,285,z);buttons.put(pos,floor);blocks.put(pos.below(),Blocks.DARK_OAK_FENCE.defaultBlockState());
            }
            var r=run(buttons,false,atSupply?State.CHOOSE:State.CRUISE);var upper=new BlockPos(-78964,286,-37801);
            targets(r).put(286,new LinkedHashMap<>(Map.of(upper,stone)));
            if(atSupply){
                call(r,"transition","back","existing refill cycle");call(r,"transition","supply","back already stable");
                set(r,"supplyPosition",mount.position());set(r,"supplyLayer",285);
                set(r,"supplyWindow",Map.of(Items.POLISHED_BLACKSTONE_BUTTON,4L));call(r,"supply");
            }else call(r,"cruise",gear);
            check(state(r)==State.CHOOSE&&get(r,"supply")==null&&current(r).size()==4,
                "unsupported Y285 targets re-entered a refill despite their placement condition: carried="+carried+", supply="+atSupply);
            check(!atSupply||((Map<?,?>)get(r,"supplyWindow")).isEmpty(),"cancelled empty refill retained its cruise continuation");
            call(r,"choose");check(current(r).isEmpty()&&ledger(r).entries().size()==4&&ledger(r).failures()==0,"unsupported targets were discarded instead of cached");
            call(r,"choose");check(state(r)==State.ARM&&(int)get(r,"layer")==286,"unsupported targets prevented the next layer after leaving refill");
        }
        blocks.clear();stock(Items.POLISHED_BLACKSTONE_BUTTON);move(new Vec3(0,241.8,0));
        var pending=p.east();blocks.put(pending,stone);
        var mixedEcho=run(Map.of(p,Blocks.POLISHED_BLACKSTONE_BUTTON.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE,AttachFace.FLOOR),pending,stone),false,State.CRUISE);
        call(mixedEcho,"cruise",gear);check(state(mixedEcho)==State.CHOOSE,"unconfirmed prediction hid the unsupported remainder");
        call(mixedEcho,"choose");check(current(mixedEcho).size()==1&&current(mixedEcho).containsKey(pending)&&ledger(mixedEcho).entries().size()==1,"support classification discarded an unconfirmed placement");
        check(state(mixedEcho)==State.CONFIRM&&get(mixedEcho,"supply")==null,"an unconfirmed placement triggered a duplicate refill");
        call(mixedEcho,"confirm");check(state(mixedEcho)==State.CONFIRM&&current(mixedEcho).containsKey(pending)&&get(mixedEcho,"supply")==null,"waiting for a receipt discarded the pending placement or started another refill");
        echoes(mixedEcho).put(pending,stone);call(mixedEcho,"confirm");check(current(mixedEcho).isEmpty()&&state(mixedEcho)==State.CHOOSE,"late receipt could not leave support classification");
        blocks.clear();GhastInventory.have=Map.of();
        var realShortage=run(Map.of(p,stone),false,State.CRUISE);call(realShortage,"cruise",gear);
        check(state(realShortage)==State.BACK && get(realShortage,"supply")==null && get(realShortage,"supplyPosition")==null,"real material shortage lost the stable original-position refill flow");
        System.out.println("Passed captured Y285 refill loop: support versus stock, cruise and pre-order supply entry, upper-layer continuation, mixed delayed receipt and genuine shortage");

        // Captured Y73 temple: a blocked, wrong-facing bed foot left its head in a zero-order refill loop.
        for(boolean atSupply:new boolean[]{false,true}){
            blocks.clear();stock(Items.STONE);move(new Vec3(-79022.0,74.3,-37821.5));
            var foot=new BlockPos(-79024,73,-37817);var head=foot.south();var above=foot.above();
            var bed=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_bed"));
            var wanted=bed.defaultBlockState().setValue(BedBlock.PART,BedPart.FOOT).setValue(BedBlock.FACING,Direction.SOUTH);
            var upper=wanted.setValue(BedBlock.PART,BedPart.HEAD);
            blocks.put(foot.below(),stone);blocks.put(head.below(),stone);blocks.put(foot,wanted.setValue(BedBlock.FACING,Direction.WEST));
            var pair=new LinkedHashMap<BlockPos,BlockState>();pair.put(foot,wanted);pair.put(head,upper);
            var r=run(pair,false,State.ARM);set(r,"finishingLayer",true);set(r,"workY",74.3);
            targets(r).put(74,new LinkedHashMap<>(Map.of(above,stone)));
            call(r,"deferPlacement",foot,"乐魂前方通道被方块遮挡");
            if(atSupply){
                call(r,"transition","choose","captured empty refill");call(r,"transition","back","back before refill");call(r,"transition","supply","back stable");
                set(r,"supplyPosition",mount.position());set(r,"supplyLayer",73);set(r,"supplyWindow",Map.of(Items.STONE,1L));call(r,"supply");
                check(state(r)==State.CHOOSE&&get(r,"supply")==null,"orphan bed head started another zero-order supply cycle");
            }else call(r,"nextStop");
            call(r,"choose");
            check(state(r)==State.CHOOSE&&current(r).isEmpty()&&ledger(r).entries().size()==2,"orphan bed head was treated as an independent material shortage");
            call(r,"choose");
            check(state(r)==State.ARM&&(int)get(r,"layer")==74&&current(r).containsKey(above)&&get(r,"supply")==null,"bed pair blocked the next layer or created a repeated order");
        }
        System.out.println("Passed captured temple Y73 bed pair: blocked primary, dependent head, pre-order supply escape and next-layer continuation");

        var bed=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_bed"));
        var bedFoot=bed.defaultBlockState().setValue(BedBlock.PART,BedPart.FOOT).setValue(BedBlock.FACING,Direction.SOUTH);
        var bedHead=bedFoot.setValue(BedBlock.PART,BedPart.HEAD);var head=p.south();
        blocks.clear();blocks.put(p.below(),stone);blocks.put(head.below(),stone);
        check(GhastProjectionPlan.canWork(client.level,p,bedFoot)&&!GhastProjectionPlan.canWork(client.level,head,bedHead),"bed halves were independently placeable");
        blocks.put(head,stone);check(GhastProjectionPlan.canWork(client.level,head,bedHead),"dependent bed head could not remove an obstructing block");blocks.remove(head);
        blocks.put(p,bedFoot.setValue(BedBlock.FACING,Direction.WEST));stock(Items.STONE);
        var repairBed=run(Map.of(p,bedFoot,head,bedHead),false,State.CHOOSE);
        ((Map<?,?>)get(repairBed,"workMaterials")).remove(p);
        boolean repairable=!blocks.get(p).hasBlockEntity();
        check(GhastProjectionPlan.canWork(client.level,p,bedFoot)==repairable && (boolean)call(repairBed,"hasLayerMaterial",GhastInventory.have)==repairable,
            "wrong bed foot must remain manual when it is a block entity, and need no spare bed for ordinary repair otherwise");
        acknowledged(repairBed,p);blocks.put(head,bedHead);call(repairBed,"prune");
        check(current(repairBed).size()==1&&current(repairBed).containsKey(head),"predicted bed head bypassed server confirmation");
        echoes(repairBed).put(head,bedHead);call(repairBed,"prune");
        check(current(repairBed).isEmpty()&&(long)get(repairBed,"confirmed")==2,"one bed placement could not confirm both halves");
        var door=Blocks.CHERRY_DOOR.defaultBlockState();var top=p.above();
        blocks.clear();blocks.put(p.below(),stone);blocks.put(p,door);
        var doorTop=door.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER);
        check(!GhastProjectionPlan.canWork(client.level,top,doorTop),"door upper half independently requested another door");
        blocks.put(top,stone);check(GhastProjectionPlan.canWork(client.level,top,doorTop),"door upper obstruction could not be removed");

        // The primary retry may create a dependent half already recorded as failed; only server evidence clears it.
        blocks.clear();stock(Items.STONE);var upperWork=p.above();
        var latePair=run(Map.of(upperWork,stone),false,State.CHOOSE);
        targets(latePair).put(p.getY(),new LinkedHashMap<>(Map.of(head,bedHead)));ledger(latePair).defer(head,bedHead.toString(),"dependent half",true);
        blocks.put(head,bedHead);call(latePair,"choose");
        check(ledger(latePair).failed(head)&&targets(latePair).get(p.getY()).containsKey(head),"failed dependent half trusted a prediction without server evidence");
        echoes(latePair).put(head,bedHead);blocks.remove(head);call(latePair,"transition","choose","echo before world update");call(latePair,"choose");
        check(ledger(latePair).failed(head),"server echo discarded a still-missing dependent half");
        blocks.put(head,bedHead);call(latePair,"transition","choose","dependent half confirmed");call(latePair,"choose");
        check(!ledger(latePair).excluded(head)&&!targets(latePair).get(p.getY()).containsKey(head),"confirmed dependent half remained in failed cache");
        System.out.println("Passed dependent bed/door placement, obstruction repair, paired confirmation and failed-cache server evidence");

        for(boolean enough:new boolean[]{false,true}){
            blocks.clear();GhastInventory.have=enough?Map.of(Items.STONE,1L):Map.of();
            var emptyRefill=run(Map.of(p,stone),false,State.CHOOSE);call(emptyRefill,"transition","back","fixture refill");call(emptyRefill,"transition","supply","fixture back stable");
            set(emptyRefill,"supplyPosition",mount.position());set(emptyRefill,"supplyLayer",p.getY());
            set(emptyRefill,"supplyWindow",Map.of(Items.COBBLESTONE,1L));
            var receipt=(GhastSupply)memory.allocateInstance(GhastSupply.class);set(receipt,"ready",true);set(receipt,"stage","check");set(emptyRefill,"supply",receipt);
            try{call(emptyRefill,"supply");check(enough&&state(emptyRefill)==State.ARM,"zero-order refill repeated despite a real material shortage");}
            catch(IllegalStateException failure){check(!enough&&failure.getMessage().contains("已停止空补货循环"),"empty refill stopped for an unrelated reason: "+failure);}
            check(get(emptyRefill,"supply")==null,"completed empty refill retained a delivery object");
        }
        System.out.println("Passed zero-order refill mismatch stop and sufficient-inventory continuation");

        for(boolean lateEcho:new boolean[]{false,true}){
            blocks.clear();blocks.put(p,stone);stock(Items.STONE);var r=run(Map.of(p,stone),false,State.FLY);call(r,"nextStop");
            for(int i=0;i<2;i++){set(r,"age",81);call(r,"confirm");call(r,"choose");check(state(r)==State.CONFIRM,"predicted block could start a replacement order");}
            set(r,"age",81);
            if(lateEcho){echoes(r).put(p,stone);call(r,"confirm");check(state(r)==State.CHOOSE&&current(r).isEmpty(),"late server echo could not resolve the original placement");}
            else {call(r,"confirm");check(state(r)==State.CHOOSE&&current(r).isEmpty()&&ledger(r).excluded(p)&&targets(r).get(p.getY()).containsKey(p),"lost echo must remain pending while other work continues");}
        }
        blocks.clear();blocks.put(p,stone);var packets=run(Map.of(p,stone),false,State.CHOOSE);
        var listener=(net.minecraft.client.multiplayer.ClientPacketListener)memory.allocateInstance(net.minecraft.client.multiplayer.ClientPacketListener.class);
        set(client.player,"connection",listener);
        field(GhastBuilder.class,"instance").set(null,packets);field(GhastBuilder.class,"running").setBoolean(null,true);
        try{
            var plan=(GhastProjectionPlan)get(packets,"plan");set(plan,"sourceChunks",new HashMap<>(Map.of(0L,List.of(p))));
            var packet=new net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket(p,stone);
            var channel=new io.netty.channel.embedded.EmbeddedChannel(GhastPacketTrace.handler(()->true));
            channel.writeInbound(packet);channel.readInbound();GhastPacketTrace.generation();
            check(!GhastPacketTrace.applied(listener,packet),"previous projection packet survived rescan");
            channel.writeInbound(packet);channel.readInbound();check(!GhastPacketTrace.applied(new Object(),packet),"old connection supplied an echo");
            channel.writeInbound(packet);channel.readInbound();check(GhastPacketTrace.applied(listener,packet)&&!GhastPacketTrace.applied(listener,packet),"duplicate or dropped applied packet");
            var chunkSection=new net.minecraft.world.level.chunk.LevelChunkSection(net.minecraft.world.level.chunk.PalettedContainerFactory.create(registries));
            chunkSection.setBlockState(0,0,0,stone);
            var section=new ClientboundSectionBlocksUpdatePacket(SectionPos.of(p),new it.unimi.dsi.fastutil.shorts.ShortOpenHashSet(new short[]{SectionPos.sectionRelativePos(p)}),chunkSection);
            var bytes=new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(),registries);
            bytes.writeInt(0).writeInt(0);bytes.writeZero(9);
            var chunk=ClientboundLevelChunkWithLightPacket.STREAM_CODEC.decode(bytes);bytes.release();
            var bundle=new ClientboundBundlePacket(List.of(packet,new ClientboundBundlePacket(List.of(section,chunk))));
            for(boolean stale:List.of(true,false)){
                channel.writeInbound(bundle);check(channel.readInbound()==bundle,"bundle changed on receipt");if(stale)GhastPacketTrace.generation();
                for(var child:List.of(packet,section,chunk)){
                    echoes(packets).clear();GhastPacketTrace.worldApplied(listener,child);
                    check((echoes(packets).get(p)==stone)!=stale,"wrong bundle accounting: "+child.type()+" stale="+stale);
                    echoes(packets).clear();GhastPacketTrace.worldApplied(listener,child);check(echoes(packets).isEmpty(),"bundle child applied twice");
                }
            }
            channel.finishAndReleaseAll();
            ((Set<BlockPos>)get(packets,"pendingEvidence")).add(p);call(packets,"deferPlacement",p,"await receipt");
            blocks.remove(p);GhastBuilder.blockEcho(p,Blocks.AIR.defaultBlockState());
            check(current(packets).containsKey(p)&&!ledger(packets).excluded(p),"authoritative rejection did not reopen current stop");
            call(packets,"deferUnchanged",p,"连续8次交互未取得进展");
            GhastBuilder.blockEcho(p,Blocks.AIR.defaultBlockState());
            check(ledger(packets).excluded(p)&&!current(packets).containsKey(p),"late rejection reopened an exhausted location");
            blocks.put(p,stone);GhastBuilder.chunkSnapshot(0,0);call(packets,"prune");
            check(current(packets).isEmpty()&&(long)get(packets,"confirmed")==1,"loaded server chunk did not confirm");
            GhastBuilder.blockEcho(p,stone);call(packets,"prune");check((long)get(packets,"confirmed")==1,"duplicate confirmation");
            blocks.remove(p);GhastBuilder.blockEcho(p,Blocks.AIR.defaultBlockState());check(current(packets).containsKey(p)&&(long)get(packets,"confirmed")==0,"server rollback lost a position");
        }finally{field(GhastBuilder.class,"running").setBoolean(null,false);field(GhastBuilder.class,"instance").set(null,null);set(client.player,"connection",null);}
        blocks.clear();stock(Items.STONE);var hud=run(Map.of(p,stone),true,State.FLY);call(hud,"publishProgress");
        String text=get(hud,"progress").toString();check(text.contains("主施工 Y241")&&text.contains("补放 Y240")&&!text.contains("本层剩"),"HUD labelled a lower-layer retry as current-layer construction");
        blocks.clear();var repaired=run(Map.of(p,stone,p.east(),stone),true,State.FLY);var book=ledger(repaired);book.completed(241);book.retryHeight(242.8);
        book.defer(p.east(),stone.toString(),"active round",false);book.beginRetry();book.defer(p,stone.toString(),"固定高度未找到可达且可交互的位置",true);
        targets(repaired).put(239,new LinkedHashMap<>(Map.of(p.below(),stone)));book.defer(p.below(),stone.toString(),"固定高度未找到可达且可交互的位置",true);
        call(repaired,"reconcileDeferred");check(!book.failed(p)&&book.failed(p.below())&&book.retrying(),"real controller failed to recheck only its active round's old range-printer false negatives");

        blocks.clear();blocks.put(p.above(),stone);stock(Items.STONE);move(new Vec3(-8,241.8,-8));
        var ownLayer=run(Map.of(p,stone),false,State.ARM);set(ownLayer,"finishingLayer",true);call(ownLayer,"nextStop");
        for(int i=0;i<102&&state(ownLayer)==State.FLY;i++)call(ownLayer,"prepareRepairRoute");
        check(state(ownLayer)==State.CRUISE&&ledger(ownLayer).entries().isEmpty(),"a same-layer side approach was deferred until its upper layer blocked it");
        move(new Vec3(-8,242.8,-8));var afterUpper=run(Map.of(p,stone),true,State.ARM);call(afterUpper,"nextStop");
        for(int i=0;i<102&&state(afterUpper)==State.FLY;i++)call(afterUpper,"prepareRepairRoute");
        check(state(afterUpper)==State.CRUISE&&current(afterUpper).size()==1&&ledger(afterUpper).entries().isEmpty(),"ordinary range-printer placement was rejected by an invented centre-ray restriction");
        for(boolean canDescend:new boolean[]{false,true}){
            move(new Vec3(-8,242.8,-8));
            var nativeRetry=run(Map.of(p,stone),true,State.ARM);set(nativeRetry,"continuous",false);
            var descent=(GhastFlight)get(nativeRetry,"flight");descent.clear=canDescend;call(nativeRetry,"nextStop");
            for(int i=0;i<102&&state(nativeRetry)==State.FLY;i++)call(nativeRetry,"prepareRepairRoute");
            var highEye=new Vec3(p.getX()+.5,client.player.getEyeY(),p.getZ()+.5);
            check(highEye.distanceTo(Vec3.atCenterOf(p))<client.player.blockInteractionRange()
                &&!(boolean)call(nativeRetry,"canClickFrom",p,stone,highEye),"occluded native click bypassed visibility");
            if(canDescend){
                check(state(nativeRetry)==State.FLY&&(boolean)get(nativeRetry,"enteringLayer")&&current(nativeRetry).containsKey(p)
                    &&!ledger(nativeRetry).failed(p)&&!descent.points.isEmpty()&&descent.points.getLast().y<mount.getY(),"native retry did not retain its target for safe descent");
                move(descent.points.getLast());descent.arrived=true;call(nativeRetry,"fly",gear);
                for(int i=0;i<102&&state(nativeRetry)==State.FLY;i++)call(nativeRetry,"prepareRepairRoute");
                var eyeOffset=client.player.getEyePosition().subtract(mount.position());
                check(state(nativeRetry)==State.FLY&&!(boolean)get(nativeRetry,"enteringLayer")&&p.equals(get(nativeRetry,"retryTarget"))
                    &&current(nativeRetry).containsKey(p)&&ledger(nativeRetry).entries().isEmpty()
                    &&(boolean)call(nativeRetry,"canClickFrom",p,stone,descent.points.getLast().add(eyeOffset)),"descent did not recheck the native placement face: state="+state(nativeRetry)+", remaining="+current(nativeRetry)+", deferred="+ledger(nativeRetry).entries()+", route="+descent.points+", workY="+get(nativeRetry,"workY"));
                move(descent.points.getLast());call(nativeRetry,"fly",gear);
                check(state(nativeRetry)==State.PRINT&&current(nativeRetry).containsKey(p)
                    &&(boolean)call(nativeRetry,"canClickFrom",p,stone,client.player.getEyePosition()),"native retry printed before reaching a visible placement stand");
            }else check(state(nativeRetry)==State.CHOOSE&&current(nativeRetry).isEmpty()&&ledger(nativeRetry).failed(p),"blocked descent allowed an occluded native click");
        }
        move(new Vec3(-8,242.8,-8));
        System.out.println("Passed native retry visibility: safe descent retains and rechecks the target; blocked descent preserves failure");

        blocks.clear();stock(Items.STONE);var partial=run(Map.of(p,stone,p.east(),stone),false,State.FLY);set(partial,"finishingLayer",true);set(partial,"retryTarget",p);blocks.put(p,stone);
        call(partial,"nextStop");check(state(partial)==State.CONFIRM,"predicted individual target was resent before acknowledgement");echoes(partial).put(p,stone);call(partial,"confirm");
        check(state(partial)==State.CHOOSE&&current(partial).size()==1&&get(partial,"retryTarget")==null,"individual receipt waited for unrelated unfinished targets");

        blocks.clear();stock(Items.STONE);var unloaded=run(Map.of(p,stone),false,State.ARM);set(unloaded,"finishingLayer",true);call(unloaded,"nextStop");
        var loaded=field(GhastPlacementTest.class,"chunksLoaded");loaded.setBoolean(null,false);
        try{
            call(unloaded,"prepareRepairRoute");check(current(unloaded).size()==1&&ledger(unloaded).entries().isEmpty(),"unloaded chunk was archived as impossible work");
            set(unloaded,"age",201);try{call(unloaded,"prepareRepairRoute");throw new AssertionError("unloaded target waited without a bound");}catch(IllegalStateException expected){check(current(unloaded).size()==1&&ledger(unloaded).entries().isEmpty(),"unloaded timeout discarded the target");}
        }finally{loaded.setBoolean(null,true);}

        // A fresh retry has no bulk-route radius. Exercise the actual cruise speed request.
        for(double radius:new double[]{0,.1,4.11})for(var block:List.of(Blocks.STONE,Blocks.CHEST)){
            blocks.clear();stock(block.asItem());move(new Vec3(-78927.79777300628,243.00396313809836,-37781.105010995845));
            var far=new BlockPos(-78961,240,-37853);blocks.put(far.below(),stone);var transfer=run(Map.of(far,block.defaultBlockState()),true,State.CRUISE);
            if(radius>0)call(transfer,"routeFor",radius);set(transfer,"retryTarget",far);set(transfer,"workY",242.86686665049098);
            var flight=(GhastFlight)get(transfer,"flight");flight.route(List.of(new Vec3(-78959,242.86686665049098,-37850.5)));
            call(transfer,"cruise",gear);
            check(flight.speedLimit==.34,"empty travel inherited a zero or stale printing radius: "+radius+", speed="+flight.speedLimit);
            check(flight.stopAtGoal,"fast transfer lost the repair target's final parking requirement");
            check(state(transfer)==State.CRUISE&&ledger(transfer).entries().isEmpty(),"speed correction changed the original work or receipt state");
        }
        blocks.clear();blocks.put(p.below(),stone);stock(Items.CHEST);move(new Vec3(0,242.8,0));
        var nativeStop=run(Map.of(p,Blocks.CHEST.defaultBlockState()),true,State.CRUISE);
        var parked=(GhastFlight)get(nativeStop,"flight");parked.route(List.of(mount.position()));parked.arrived=true;
        call(nativeStop,"cruise",gear);check(state(nativeStop)==State.PRINT,"a verified native parking stop entered a second settle loop");

        for(boolean allCarried:new boolean[]{false,true}){
            blocks.clear();move(new Vec3(0,241.8,0));stock(allCarried?new Item[]{Items.STONE,Items.SANDSTONE_SLAB}:new Item[]{Items.STONE});
            var mixed=run(Map.of(p,stone,p.east(),Blocks.SANDSTONE_SLAB.defaultBlockState()),false,State.CHOOSE);
            set(mixed,"layerMaterialsChecked",false);call(mixed,"choose");
            check(state(mixed)==(allCarried?State.ARM:State.BACK),"a new mixed-material layer used only the carried type or unnecessarily reordered a full batch");
            check((boolean)get(mixed,"layerMaterialsChecked")&&current(mixed).size()==2,"layer preparation discarded work or failed to bound its material check");
            if(!allCarried){
                @SuppressWarnings("unchecked")var window=(Map<Item,Long>)get(mixed,"supplyWindow");
                check(window.containsKey(Items.SANDSTONE_SLAB),"initial layer supply did not reserve the missing material");
            }
        }
        blocks.clear();stock(Items.STONE);move(new Vec3(0,241.8,0));
        var changeLayer=run(Map.of(p,stone),false,State.CHOOSE);var nextMaterial=p.above();
        targets(changeLayer).put(241,new LinkedHashMap<>(Map.of(nextMaterial,Blocks.SANDSTONE_SLAB.defaultBlockState())));
        set(get(changeLayer,"plan"),"buildItems",new LinkedHashSet<>(List.of(Items.STONE,Items.SANDSTONE_SLAB)));
        acknowledged(changeLayer,p);call(changeLayer,"choose");
        check((int)get(changeLayer,"layer")==241&&state(changeLayer)==State.BACK,"completing a layer did not prepare the next layer's missing material before moving");
        System.out.println("Passed actual cruise speed after restore, native parking without duplicate settling, mixed-material preparation and real next-layer entry");

        // Replay the incident's 539 unattempted positions through actual coordinator stages.
        blocks.clear();stock(Items.STONE);move(new Vec3(0,241.8,0));var batch=new LinkedHashMap<BlockPos,BlockState>();
        for(int i=0;i<539;i++)batch.put(new BlockPos(i%23,240,i/23),stone);
        var whole=run(batch,false,State.CRUISE);var upper=new BlockPos(0,241,0);targets(whole).put(241,new LinkedHashMap<>(Map.of(upper,stone)));
        @SuppressWarnings("unchecked")var work=(Map<BlockPos,GhastWorkMaterials.Requirement>)get(whole,"workMaterials");work.put(upper,GhastWorkMaterials.observe(Blocks.AIR.defaultBlockState(),new Item[]{Items.STONE}));
        call(whole,"nextStop");int placed=0,refills=0,steps=0;
        while((int)get(whole,"layer")==240&&steps++<10000){
            set(whole,"ticks",steps*5);
            switch(state(whole)){
                case CHOOSE->call(whole,"choose");
                case ARM->call(whole,"beginRoute");
                case FLY->call(whole,"prepareRepairRoute");
                case CRUISE->{
                    var flight=(GhastFlight)get(whole,"flight");check(!flight.points.isEmpty(),"individual normal work had no checked route");move(flight.points.getLast());
                    var target=(BlockPos)get(whole,"retryTarget");
                    if(target==null){
                        check(flight.passStart!=null && (boolean)get(whole,"finishingLayer"),"missing target outside a grouped pass");
                        var start=flight.passStart;var end=flight.points.getLast();
                        int samples=Math.max(1,(int)Math.ceil(start.distanceTo(end)*2));
                        long carried=GhastInventory.have.getOrDefault(Items.STONE,0L);
                        for(int sample=0;sample<=samples;sample++){
                            move(start.lerp(end,(double)sample/samples));var eye=client.player.getEyePosition();
                            for(var pos:List.copyOf(current(whole).keySet())){
                                if(carried==0)break;
                                if(blocks.containsKey(pos)||eye.distanceTo(Vec3.atCenterOf(pos))>client.player.blockInteractionRange()-.4)continue;
                                check(pos.getY()==240 && GhastPlacement.rangeOnly(true,false,client.level.getBlockState(pos)),"invalid grouped receipt");
                                acknowledged(whole,pos);carried--;placed++;
                            }
                        }
                        GhastInventory.have=Map.of(Items.STONE,carried);flight.arrived=true;call(whole,"cruise",gear);flight.arrived=false;
                        break;
                    }
                    check(target.getY()==240,"same-layer work silently changed its Y");
                    var eye=client.player.getEyePosition();var aim=Vec3.atCenterOf(target);
                    check(eye.distanceTo(aim)<=client.player.blockInteractionRange()-.4&&GhastPlacement.rangeOnly(true,false,client.level.getBlockState(target)),"simulated receipt violated the original fast-printer range contract");
                    acknowledged(whole,target);placed++;
                    GhastInventory.have=Map.of(Items.STONE,GhastInventory.have.get(Items.STONE)-1);call(whole,"cruise",gear);
                }
                case PRINT->{
                    var eye=client.player.getEyePosition();double reach=client.player.blockInteractionRange()-.25;
                    long carried=GhastInventory.have.getOrDefault(Items.STONE,0L);
                    for(var pos:List.copyOf(current(whole).keySet())){
                        if(carried==0)break;
                        if(!blocks.containsKey(pos)&&eye.distanceTo(Vec3.atCenterOf(pos))<reach){acknowledged(whole,pos);carried--;placed++;}
                    }
                    GhastInventory.have=Map.of(Items.STONE,carried);call(whole,"print",gear);
                }
                case BACK->{call(whole,"transition","supply","isolated bot delivery");stock(Items.STONE);refills++;call(whole,"transition","arm","isolated original receipt reconciled");}
                default->throw new AssertionError("unexpected stage in full-layer replay: "+state(whole));
            }
        }
        check(placed==539&&refills==8&&(int)get(whole,"layer")==241&&state(whole)==State.ARM&&ledger(whole).entries().isEmpty(),"whole layer: placed="+placed+" receipts="+refills+" layer="+get(whole,"layer")+" phase="+state(whole)+" remaining="+current(whole).size()+" steps="+steps);
        journal.flush();check(journal.failure().isEmpty(),journal.failure());
        String events=Files.readString(journal.directory().resolve("events.jsonl"));check(!events.contains("state_transition_rejected"),"full coordinator replay contained a rejected transition");
        System.out.println("Passed actual coordinator replay: all route exits, same-layer support/refill, ranged versus native covered targets, unloaded targets, bounded/individual/later echoes, honest HUD and539 in-reach normal placements with8 refill cycles before Y241");
    }
    static void cachedRetryMaterials()throws Exception{
        blocks.clear();var stone=Blocks.STONE.defaultBlockState();var normal=new BlockPos(-79021,102,-37817);
        move(new Vec3(-79019.44405,103.21200405070647,-37816.06088));
        var run=run(Map.of(normal,stone),false,State.CHOOSE);call(run,"routeFor",4.0);
        var lantern=Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING,true);
        int[][] locations={{-79021,-37817},{-79021,-37813},{-79021,-37809},{-79017,-37806},{-79017,-37802},{-79021,-37799},{-79021,-37795},{-79021,-37791}};
        targets(run).clear();set(run,"current",new LinkedHashMap<BlockPos,BlockState>());
        for(var loc:locations){var pos=new BlockPos(loc[0],101,loc[1]);blocks.put(pos.above(),stone);targets(run).computeIfAbsent(101,k->new LinkedHashMap<>()).put(pos,lantern);ledger(run).defer(pos,lantern.toString(),"本层施工后仍不满足支撑或放置条件",false);}
        var future=new BlockPos(-79021,103,-37817);targets(run).put(103,new LinkedHashMap<>(Map.of(future,stone)));
        GhastInventory.have=Map.of(Items.LANTERN,2L);call(run,"choose");
        check(state(run)==State.BACK&&(int)get(run,"layer")==102&&current(run).size()==8,"Y102 completion reused its old route instead of preparing eight deferred Y101 lanterns before flying");
        check(((Map<Item,Long>)get(run,"supplyWindow")).getOrDefault(Items.LANTERN,0L)==8L,"deferred material window omitted the six lanterns that must be replenished");
        for(int i=0;i<2;i++)acknowledged(run,new BlockPos(locations[i][0],101,locations[i][1]));
        call(run,"prune");GhastInventory.have=Map.of();
        var saved=ledger(run).snapshot();
        String capture=System.getenv("TSLHUB_LANTERN_CHECKPOINT");
        if(capture!=null){
            var disk=com.google.gson.JsonParser.parseString(Files.readString(Path.of(capture))).getAsJsonObject();
            check(disk.get("phase").getAsString().equals("paused")&&disk.get("mainLayer").getAsInt()==102&&!disk.has("unresolvedOrder"),"expected paused Y102 with no pending withdrawal");
            saved=disk.getAsJsonObject("deferredWork");
        }
        var left=new LinkedHashMap<>(current(run));check(left.size()==6,"the first two lanterns were not confirmed");
        var remaining=new LinkedHashMap<>(left);remaining.put(future,stone);
        var resume=run(remaining,false,State.CHOOSE);set(resume,"deferred",GhastDeferredWork.read(saved));
        set(resume,"resumeLayer",102);var plan=get(resume,"plan");set(plan,"highestPlaced",102);
        set(plan,"materialLedger",ledger(resume));set(plan,"layers",new TreeMap<>());set(plan,"deferredCosts",new LinkedHashMap<>());
        for(var pos:left.keySet())call(plan,"countMaterial",pos,new ItemStack(Items.LANTERN),1L);
        call(plan,"countMaterial",normal.below(3),new ItemStack(Items.STONE),1L);call(plan,"countMaterial",future,new ItemStack(Items.STONE),1L);
        check(call(plan,"previewDemand").equals(Map.of(Items.LANTERN,6L,Items.STONE,1L)),"paused project preview omitted cached lanterns or counted an unrelated lower-layer gap");
        call(resume,"selectScannedWork");
        check(current(resume).equals(left)&&(int)get(resume,"layer")==102&&(double)get(resume,"workY")==saved.get("retryHeight").getAsDouble(),"resume skipped recorded lanterns or lost their working height");
        call(resume,"choose");
        check(state(resume)==State.BACK&&get(resume,"supplyWindow").equals(Map.of(Items.LANTERN,6L)),"resume requested future-layer materials before the six remaining lanterns");
        call(resume,"transition","supply","test supply");GhastInventory.have=Map.of(Items.LANTERN,6L,Items.STONE,1L);
        call(resume,"transition","arm","test physical pickup");
        var last=left.keySet().stream().reduce((a,b)->b).orElseThrow();
        for(var pos:left.keySet())if(!pos.equals(last))acknowledged(resume,pos);
        call(resume,"transition","choose","five server confirmations");call(resume,"choose");
        check(state(resume)==State.ARM&&current(resume).keySet().equals(Set.of(last))&&(int)get(resume,"layer")==102,"advanced before the last lantern was confirmed");
        acknowledged(resume,last);call(resume,"transition","choose","last lantern confirmed");call(resume,"choose");
        check((int)get(resume,"layer")==103&&ledger(resume).entries().isEmpty()&&current(resume).containsKey(future),"failed to advance after the final lantern");
        blocks.clear();stock(Items.STONE);move(new Vec3(0,241.8,0));
        System.out.println("LANTERN_RESUME_OK cached=8 carried=2 resumed=6 confirmed=6 nextLayer=103");
    }
    static void cathedralDeparture()throws Exception{
        var origin=new Vec3(-79020.89085264779,150.2320576047552,-37764.55000001192);
        var rejected=new Vec3(-79023,150.3,-37764.5);
        var cells=new LinkedHashMap<BlockPos,BlockState>();var stone=Blocks.STONE.defaultBlockState();
        for(int i=0;i<58;i++)cells.put(new BlockPos(-79024-i%8,149,-37771-i/8),stone);
        blocks.clear();stock(Items.STONE);move(origin);var r=run(cells,false,State.CRUISE);
        set(r,"finishingLayer",true);set(r,"workY",150.3);var p=cells.keySet().iterator().next();
        set(r,"retryTarget",p);var higher=p.above();targets(r).put(150,new LinkedHashMap<>(Map.of(higher,stone)));
        check((boolean)call(r,"retryDeparture",p,rejected)&&state(r)==State.FLY && p.equals(get(r,"repairTarget"))
            && current(r).size()==58 && !ledger(r).excluded(p),"first-step collision consumed a distant block or switched floors");
        check((boolean)call(r,"rejectedExit",origin,rejected) && !(boolean)call(r,"rejectedExit",origin,origin.add(-1,0,1)),
            "planner reused the bad exit or rejected the other direction");
        check(!(boolean)call(r,"retryDeparture",p,rejected) && current(r).size()==58 && (int)get(r,"layer")==149,
            "a second identical failure swept through the batch");
        set(r,"retryTarget",p);check((boolean)call(r,"liftDeparture",p),"clear short lift unavailable at a blocked exit");
        var f=(GhastFlight)get(r,"flight");f.arrived=true;move(origin.add(0,.75,0));
        call(r,"prepareRepairRoute");check(!(boolean)get(r,"liftingDeparture") && p.equals(get(r,"repairTarget")),"short lift lost the original target");
        int tries=0;while(p.equals(get(r,"repairTarget"))&&tries++<105)call(r,"prepareRepairRoute");
        check(state(r)==State.CRUISE && p.equals(get(r,"retryTarget")) && current(r).size()==58,"alternate route failed to reach the original target");
        acknowledged(r,p);call(r,"prune");
        check(current(r).size()==57&&(int)get(r,"layer")==149&&ledger(r).entries().stream().noneMatch(e->e.pos().equals(p)),"arrival or a single echo consumed the remainder");
        for(var left:List.copyOf(current(r).keySet()))acknowledged(r,left);
        call(r,"transition","choose","server confirmed remainder");call(r,"choose");
        check((int)get(r,"layer")==150 && current(r).containsKey(higher),"upper layer failed to open after actual confirmations");
        move(new Vec3(0,241.8,0));blocks.clear();
        System.out.println("Y149_DEPARTURE_OK retained=58 firstConfirmation=1 sameLayerRemaining=57");
    }
    static void restoreCathedralLayer()throws Exception{
        var stone=Blocks.STONE.defaultBlockState();var old=new BlockPos(-79024,149,-37771);
        var dependent=old.east();var done=old.west();var other=old.below();var upper=old.above();
        var r=run(new LinkedHashMap<>(Map.of(old,stone,dependent,stone,other,stone,upper,stone)),false,State.CHOOSE);
        var book=ledger(r);book.completed(149);call(book,"keepOnLayer",old,stone.toString());call(book,"keepOnLayer",dependent,stone.toString());
        call(book,"keepOnLayer",done,stone.toString());book.defer(other,stone.toString(),"乐魂前方通道被方块遮挡",true);
        book=GhastDeferredWork.read(book.snapshot());set(r,"deferred",book);
        set(r,"resumeLayer",150);set(get(r,"plan"),"highestPlaced",150);
        set(r,"reconciling",true);call(r,"selectScannedWork");
        check(book.completedThrough()==149&&!book.failed(old),"an unsettled order rewound the live supply operation or lost pending recovery");
        set(r,"reconciling",false);call(r,"selectScannedWork");call(r,"choose");
        check((int)get(r,"layer")==149&&current(r).keySet().equals(Set.of(old,dependent))&&book.failed(other)
            && book.entries().stream().noneMatch(e->e.pos().equals(done)),"old exit failures, already confirmed or unrelated cells were restored incorrectly");
        acknowledged(r,old);acknowledged(r,dependent);call(r,"transition","choose","confirmed recovered work");call(r,"choose");
        check((int)get(r,"layer")==150 && current(r).containsKey(upper),"repaired legacy layer did not rejoin current construction");
        blocks.clear();System.out.println("Y149_RESTORE_OK preserved original order and legacy ledger, resumed active work before Y150");
    }
    static void realtimeRoute()throws Exception{
        blocks.clear();stock(Items.STONE);move(new Vec3(-6,241.3,.5));
        var stone=Blocks.STONE.defaultBlockState();var cells=new LinkedHashMap<BlockPos,BlockState>();
        for(int x=0;x<=28;x++)cells.put(new BlockPos(x,240,0),stone);
        var missed=new BlockPos(2,240,0);var last=new BlockPos(28,240,0);
        var run=run(cells,false,State.ARM);set(run,"routeRound",0);
        call(run,"windowDemand");var prepared=get(run,"workRoute");call(run,"beginRoute");
        var flight=(GhastFlight)get(run,"flight");var goal=flight.goal();
        check(state(run)==State.CRUISE && get(run,"workRoute")==prepared && goal.x>20,"opening material and flight geometry diverged");
        for(var p:cells.keySet())if(!p.equals(missed)&&!p.equals(last))acknowledged(run,p);
        call(run,"prune");move(new Vec3(13,241.3,.5));
        ((Map<BlockPos,Integer>)get(run,"intentTick")).put(missed,0);set(run,"ticks",5);
        call(run,"cruise",gear);check(state(run)==State.CRUISE,"fresh placement was retried before its echo window");
        set(run,"ticks",15);call(run,"cruise",gear);
        check(state(run)==State.FLY && missed.equals(get(run,"repairTarget")),"missed intermediate cell waited for the end of the layer");
        call(run,"prepareRepairRoute");
        check(state(run)==State.CRUISE && flight.goal().x>missed.getX()+3 && flight.goal().x<13,"repair flew to the block centre");
        move(flight.goal());acknowledged(run,missed);set(run,"ticks",20);call(run,"cruise",gear);
        check(get(run,"liveTarget")==null && flight.goal().equals(goal) && current(run).keySet().equals(Set.of(last)),"local repair lost the main waypoint or already confirmed work");
        call(run,"publishProgress");check(((List<String>)get(run,"progress")).stream().anyMatch(line->line.contains("不含临时合成")),"missing construction ETA");

        blocks.clear();move(new Vec3(0,241.3,.5));var slab=Blocks.SANDSTONE_SLAB.defaultBlockState();
        var replacement=new BlockPos(25,240,0);var changed=run(Map.of(last,stone,replacement,slab),false,State.ARM);
        stock(Items.STONE,Items.SANDSTONE_SLAB);set(changed,"routeRound",0);call(changed,"windowDemand");call(changed,"beginRoute");
        acknowledged(changed,replacement);call(changed,"prune");stock(Items.STONE);
        var oldRun=field(GhastBuilder.class,"instance").get(null);var wasRunning=field(GhastBuilder.class,"running").get(null);
        try{
            field(GhastBuilder.class,"instance").set(null,changed);field(GhastBuilder.class,"running").set(null,true);
            var wrong=slab.setValue(SlabBlock.TYPE,SlabType.TOP);
            blocks.put(replacement,wrong);GhastBuilder.blockEcho(replacement,wrong);
            check((boolean)call(changed,"hasWorkMaterial",Map.entry(replacement,slab),GhastInventory.have),
                "an empty replacement stack prevented removal of a wrong-state slab");
            blocks.remove(replacement);GhastBuilder.blockEcho(replacement,Blocks.AIR.defaultBlockState());GhastBuilder.blockEcho(replacement,Blocks.AIR.defaultBlockState());
            var queued=(Map<BlockPos,BlockState>)get(changed,"nextBatch");
            check(current(changed).keySet().equals(Set.of(last)) && queued.keySet().equals(Set.of(replacement)),
                "duplicate break echoes lost a cell or interrupted the active batch");
            check(!GhastBuilder.visibleInProjection(replacement) && !GhastBuilder.contains(replacement)
                && GhastBuilder.plannedPrinterTarget(replacement).isAir() && GhastBuilder.plannedPrinterTarget(last).equals(stone)
                && GhastBuilder.visibleInProjection(last),"renderer or printer exposed an unfunded cell");
            var window=(Map<Item,Long>)call(changed,"windowDemand");
            check(!window.containsKey(Items.SANDSTONE_SLAB),"a replacement used this load's stock");
            move(new Vec3(22,241.3,.5));set(changed,"ticks",10);call(changed,"cruise",gear);
            check(state(changed)==State.CRUISE && get(changed,"refillTarget")==null,"an in-range mined cell interrupted the funded work");
            field(GhastBuilder.class,"instance").set(null,oldRun);field(GhastBuilder.class,"running").set(null,wasRunning);
            acknowledged(changed,last);call(changed,"transition","choose","end of batch");call(changed,"choose");
            check(state(changed)==State.BACK && current(changed).keySet().equals(Set.of(replacement))
                && get(changed,"supplyWindow").equals(Map.of(Items.SANDSTONE_SLAB,1L))
                && ((Map<?,?>)get(changed,"visibleBatch")).containsKey(replacement),"last-batch repair was lost or overordered");
            call(changed,"transition","supply","on original anchor");set(changed,"supplyPosition",mount.position());set(changed,"supplyLayer",240);
            stock(Items.STONE,Items.SANDSTONE_SLAB);call(changed,"supply");
            check(state(changed)==State.ARM && get(changed,"supply")==null,"late pickup submitted a duplicate order");
            field(GhastBuilder.class,"instance").set(null,changed);field(GhastBuilder.class,"running").set(null,true);
            check(GhastBuilder.plannedPrinterTarget(replacement).equals(slab) && GhastBuilder.visibleInProjection(replacement)
                && GhastBuilder.plannedPrinterTarget(last).isAir(),"printer and mesh did not switch to the replacement order");
            call(changed,"resetBatchRoute",false);
            check(!GhastBuilder.visibleInProjection(last) && !GhastBuilder.visibleInProjection(replacement)
                && !GhastBuilder.contains(replacement) && GhastBuilder.plannedPrinterTarget(replacement).isAir(),"route reset exposed the complete schematic");
            call(changed,"windowDemand");
            check(GhastBuilder.plannedPrinterTarget(replacement).equals(slab),"the next plan did not re-enable the owed position");
        }finally{
            field(GhastBuilder.class,"instance").set(null,oldRun);field(GhastBuilder.class,"running").set(null,wasRunning);
            blocks.clear();stock(Items.STONE);move(new Vec3(0,241.8,0));
        }
        System.out.println("Passed shared layer plan, in-flight missed window, range-edge detour, cursor resume, delayed echo, mined cell and late stock");
    }
    static void mixedBatchShortage()throws Exception{
        blocks.clear();move(new Vec3(-4,241.3,.5));GhastInventory.empty=0;
        try{
            var cells=new LinkedHashMap<BlockPos,BlockState>();
            var missing=List.of(Blocks.CHISELED_QUARTZ_BLOCK,Blocks.QUARTZ_BRICKS,Blocks.BONE_BLOCK,Blocks.CHISELED_QUARTZ_BLOCK,Blocks.QUARTZ_BRICKS);
            for(int x=0;x<missing.size();x++)cells.put(new BlockPos(x,240,0),missing.get(x).defaultBlockState());
            for(int x=5;x<15;x++)cells.put(new BlockPos(x,240,0),Blocks.DIRT.defaultBlockState());
            var future=new BlockPos(30,240,0);cells.put(future,Blocks.STONE.defaultBlockState());
            var run=run(cells,false,State.CHOOSE);set(run,"routeRound",0);set(run,"layerMaterialsChecked",false);
            GhastInventory.have=Map.of(Items.CHISELED_QUARTZ_BLOCK,2L,Items.QUARTZ_BRICKS,2L,Items.BONE_BLOCK,1L,Items.DIRT,10L);
            call(run,"choose");check(state(run)==State.ARM && !current(run).containsKey(future),"unfunded future target entered the first load");
            call(run,"beginRoute");move(new Vec3(2,241.3,.5));set(run,"ticks",10);
            var sent=new BlockPos(2,240,0);var air=Blocks.AIR.defaultBlockState();
            var instance=field(GhastBuilder.class,"instance");var running=field(GhastBuilder.class,"running");
            var oldRun=instance.get(null);boolean oldActive=running.getBoolean(null);
            try{
                instance.set(null,run);running.setBoolean(null,true);
                set(run,"lastMaterialTarget",sent);set(run,"lastPrintMaterial",Items.BONE_BLOCK);
                ((Set<BlockPos>)get(run,"pendingEvidence")).add(sent);
                ((Map<BlockPos,Integer>)get(run,"intentTick")).put(sent,10);
                check(GhastBuilder.waitingForMaterialSwitch(air,new Item[]{Items.QUARTZ_BRICKS})
                    && !GhastBuilder.waitingForMaterialSwitch(air,new Item[]{Items.BONE_BLOCK})
                    && !GhastBuilder.waitingForMaterialSwitch(air,new Item[]{}),"unconfirmed placement failed to isolate a different block material");
                set(run,"ticks",22);
                check(!GhastBuilder.waitingForMaterialSwitch(air,new Item[]{Items.QUARTZ_BRICKS}),"a missing confirmation locked material switching");
                set(run,"ticks",10);GhastBuilder.blockEcho(sent,air);
                check(!GhastBuilder.waitingForMaterialSwitch(air,new Item[]{Items.QUARTZ_BRICKS}),"server response did not release the material change");
            }finally{instance.set(null,oldRun);running.setBoolean(null,oldActive);}
            GhastInventory.have=Map.of(Items.DIRT,10L); // Units consumed at five wrong positions on the captured Y144 run.
            call(run,"cruise",gear);
            check(state(run)==State.CRUISE && get(run,"refillTarget")==null,"an ordinary missing item interrupted a funded pass");
            check(current(run).size()==15,"one hotbar swap split the batch");
            set(run,"ticks",14);GhastInventory.have=Map.of(Items.DIRT,10L,Items.QUARTZ_BRICKS,2L);
            call(run,"cruise",gear);
            set(run,"ticks",27);GhastInventory.have=Map.of(Items.DIRT,10L);call(run,"cruise",gear);
            check(current(run).size()==12,"stable missing stock and a second short swap were treated alike");
            set(run,"ticks",44);call(run,"cruise",gear);
            check(current(run).size()==10 && current(run).values().stream().allMatch(s->s.is(Blocks.DIRT)),"stable ordinary shortages stayed in the current projection");
            for(var p:List.copyOf(current(run).keySet()))acknowledged(run,p);
            GhastInventory.empty=20;GhastInventory.have=Map.of(Items.BONE_BLOCK,1L);
            call(run,"transition","choose","dirt pass finished");call(run,"choose");
            check(state(run)==State.ARM && current(run).keySet().equals(Set.of(sent)),"a funded gap was sent to the next order");
            acknowledged(run,sent);GhastInventory.have=Map.of();call(run,"transition","choose","returned material placed");call(run,"choose");
            check(state(run)==State.CHOOSE,"a single inventory sample opened the next order");
            set(run,"ticks",56);set(run,"pauseAfterBatch",true);call(run,"choose");
            check(state(run)==State.CHOOSE && current(run).isEmpty() && ((Map<?,?>)get(run,"nextBatch")).size()==5,"batch-end pause promoted queued work or opened a pickup");
            set(run,"pauseAfterBatch",false);call(run,"choose");
            var need=Map.of(Items.CHISELED_QUARTZ_BLOCK,2L,Items.QUARTZ_BRICKS,2L,Items.STONE,1L);
            check(state(run)==State.BACK && get(run,"supplyWindow").equals(need) && current(run).size()==5,"stable shortages did not join the next pickup");
            System.out.println("MIXED_BATCH_SHORTAGE_OK hotbar swaps, late stock and funded cells finished before next order");
        }finally{blocks.clear();stock(Items.STONE);GhastInventory.empty=27;move(new Vec3(0,241.8,0));}
    }
    static void routeBatches()throws Exception{
        blocks.clear();stock();move(new Vec3(-6,241.3,.5));GhastInventory.empty=4; // one receipt slot
        try{
            var stone=Blocks.STONE.defaultBlockState();var slab=Blocks.SANDSTONE_SLAB.defaultBlockState();
            var cells=new LinkedHashMap<BlockPos,BlockState>();
            for(int x=0;x<70;x++)cells.put(new BlockPos(x,240,0),stone);
            var tail=new BlockPos(70,240,0);cells.put(tail,slab);
            var run=run(cells,false,State.CHOOSE);set(run,"routeRound",0);set(run,"layerMaterialsChecked",false);call(run,"choose");
            check(state(run)==State.BACK && get(run,"supplyWindow").equals(Map.of(Items.STONE,64L)),"first order included a later colour or exceeded real receipt space");
            check(((GhastPrinter)get(run,"printer")).displayedLayer==240,"pickup kept the previous render layer until takeoff");
            check(current(run).size()==64 && current(run).keySet().stream().allMatch(p->p.getX()<64),"print mask diverged from the first order");
            GhastInventory.have=Map.of(Items.STONE,60L,Items.SANDSTONE_SLAB,1L);
            call(run,"selectBatch",GhastInventory.have,true);
            check(current(run).size()==60&&!current(run).containsKey(tail),"a partial receipt sent the printer after surplus materials beyond the first shortage");
            call(run,"transition","supply","partial receipt");call(run,"transition","arm","funded prefix");call(run,"beginRoute");
            var goal=((GhastFlight)get(run,"flight")).goal();
            check(goal.x<64 && goal.x>52,"last waypoint was not clipped to funded positions");
            move(goal);
            for(var p:List.copyOf(current(run).keySet()))acknowledged(run,p);
            // A newly mined block behind us needs to be included with regular work, exactly once.
            var repair=new BlockPos(5,240,0);call(run,"prune");blocks.remove(repair);
            targets(run).get(240).put(repair,stone);
            ((Map<BlockPos,BlockState>)get(run,"nextBatch")).put(repair,stone);
            ((Set<BlockPos>)get(run,"replacements")).add(repair);
            GhastInventory.have=Map.of(Items.SANDSTONE_SLAB,1L);
            call(run,"transition","choose","prefix confirmed");call(run,"choose");
            check(state(run)==State.BACK && current(run).size()==12 && (int)get(run,"layer")==240,"advanced the layer instead of promoting its remainder");
            check(get(run,"supplyWindow").equals(Map.of(Items.STONE,11L,Items.SANDSTONE_SLAB,1L)),"next plan did not combine the mined cell with ten ordinary placements and the carried slab");

            blocks.clear();stock();move(new Vec3(-6,241.3,.5));GhastInventory.empty=5;
            cells.clear();
            for(int x=0;x<200;x++)cells.put(new BlockPos(x,240,0),stone);
            var distant=new BlockPos(199,240,0);cells.put(distant,slab);
            var debt=run(cells,false,State.CHOOSE);set(debt,"layerMaterialsChecked",false);
            ((Set<BlockPos>)get(debt,"replacements")).add(distant);
            call(debt,"choose");
            check(get(debt,"supplyWindow").equals(Map.of(Items.STONE,64L,Items.SANDSTONE_SLAB,1L)) &&
                current(debt).containsKey(distant) && current(debt).size()==65,"a distant owed repair slipped past the next receipt");
            GhastInventory.empty=0;stock(Items.STONE);
            var full=run(cells,false,State.CHOOSE);set(full,"layerMaterialsChecked",false);
            ((Set<BlockPos>)get(full,"replacements")).add(distant);
            call(full,"choose");
            check(state(full)==State.ARM && current(full).size()==64 && !current(full).containsKey(distant)
                && ((Map<?,?>)get(full,"nextBatch")).containsKey(distant),"a mined cell blocked funded work with a full inventory");
        }finally{GhastInventory.empty=27;blocks.clear();stock(Items.STONE);move(new Vec3(0,241.8,0));}
    }
    @SuppressWarnings("unchecked")
    static void waypointPreview()throws Exception{
        blocks.clear();stock(Items.STONE);move(new Vec3(0,241.3,0));
        var cells=new LinkedHashMap<BlockPos,BlockState>();
        for(int x=0;x<5;x++)for(int z=0;z<5;z++)cells.put(new BlockPos(18*x,240,19*z),Blocks.STONE.defaultBlockState());
        var run=run(cells,false,State.CRUISE);set(run,"observedMount",mount);
        var flight=(GhastFlight)get(run,"flight");var queue=new ArrayList<Vec3>();
        for(int i=1;i<=14;i++)queue.add(new Vec3(i,241.3,1));flight.route(queue);
        var instance=field(GhastBuilder.class,"instance");var running=field(GhastBuilder.class,"running");
        var previous=instance.get(null);boolean active=running.getBoolean(null);var oldGizmos=get(client,"perTickGizmos");
        try{
            var collector=new net.minecraft.gizmos.SimpleGizmoCollector();set(client,"perTickGizmos",collector);
            instance.set(null,run);running.setBoolean(null,true);call(run,"drawGuidance",client);
            var drawn=collector.getGizmos().stream().map(g->g.gizmo()).toList();
            var lines=drawn.stream().filter(net.minecraft.gizmos.LineGizmo.class::isInstance).map(net.minecraft.gizmos.LineGizmo.class::cast).toList();
            var labels=drawn.stream().filter(net.minecraft.gizmos.TextGizmo.class::isInstance).map(net.minecraft.gizmos.TextGizmo.class::cast).toList();
            check(drawn.size()==30 && lines.size()==10 && labels.size()==10,"preview did not render ten lines, markers and labels");
            var from=client.player.getBoundingBox().getCenter();
            for(int i=0;i<10;i++){
                check(lines.get(i).start().equals(from) && lines.get(i).end().equals(queue.get(i)) && labels.get(i).text().equals(""+(i+1)),"rendered route or numbering out of order");from=queue.get(i);
            }
            var branch=new Vec3(-5,241.3,2);flight.route(List.of(branch));
            check(call(run,"guidanceWaypoints","cruise").equals(List.of(branch)) && ((List<?>)call(run,"guidanceWaypoints","supply")).isEmpty(),"replanning or supplying retained stale waypoints");
            var work=call(run,"routeFor",5d);var route=(List<LayerRoute.Point>)get(run,"route");check(route.size()>2,"preview fixture needs multiple legs");
            set(run,"stop",1);set(run,"baseWorkY",241.3);set(run,"upperWorkY",242.3);
            ((List<Boolean>)get(work,"raised")).set(1,true);
            var preview=(List<Vec3>)call(run,"guidanceWaypoints","cruise");
            check(preview.getFirst().equals(branch) && preview.get(1).equals(new Vec3(branch.x,242.3,branch.z))
                && preview.get(2).equals(new Vec3(route.get(1).x(),242.3,route.get(1).z())),"repair did not rejoin the scheduled leg at its raised height");
            set(run,"repairTarget",cells.keySet().iterator().next());check(((List<?>)call(run,"guidanceWaypoints","fly")).isEmpty(),"a pending repair search drew its obsolete route");
        }finally{instance.set(null,previous);running.setBoolean(null,active);set(client,"perTickGizmos",oldGizmos);move(new Vec3(0,241.8,0));}
        System.out.println("Passed native gizmo preview: ten numbered points from the rider, live reroute, lowered/raised legs and supply reset");
    }
    static void waypointSpeed()throws Exception{
        blocks.clear();stock(Items.STONE);var stone=Blocks.STONE.defaultBlockState();
        var behind=new BlockPos(-3,240,0);var far=new BlockPos(30,240,0);
        try{
            for(double x:new double[]{0,2.7}){
                move(new Vec3(x,241.3,.5));set(mount,"deltaMovement",new Vec3(.30,0,0));
                var run=run(Map.of(behind,stone,far,stone),false,State.CRUISE);set(run,"workY",241.3);
                var flight=(GhastFlight)get(run,"flight");flight.route(List.of(new Vec3(20,241.3,.5)));
                call(run,"cruise",gear);
                check(flight.speedLimit==(x==0?.34:0),"speed "+flight.speedLimit+" ignored the real remaining click distance at "+x);
                double before=flight.speedLimit;
                ((Map<BlockPos,Integer>)get(run,"intentTick")).put(behind,0);
                for(int t=1;t<12;t++){set(run,"ticks",t);call(run,"cruise",gear);
                    check(flight.speedLimit==before,"an unacknowledged rear click pulsed the throttle at tick "+t);}
                set(run,"ticks",12);call(run,"cruise",gear);
                check(flight.speedLimit<=before,"an expired click escaped its deadline");
            }
        }finally{set(mount,"deltaMovement",Vec3.ZERO);move(new Vec3(0,241.8,0));}
    }
    @SuppressWarnings("unchecked")
    static void emptyBagFlight()throws Exception{
        blocks.clear();stock();move(new Vec3(0,241.3,.5));
        var p=new BlockPos(25,240,0);var wanted=Blocks.STONE.defaultBlockState();
        var run=run(Map.of(p,wanted),false,State.CRUISE);
        set(run,"visibleBatch",current(run));set(run,"workY",244d);
        ((Set<BlockPos>)get(run,"replacements")).add(p);
        var f=(GhastFlight)get(run,"flight");f.route(List.of(new Vec3(15,244,.5)));
        call(run,"cruise",gear);
        check(state(run)==State.CHOOSE && Double.isNaN(f.speedLimit),"empty repair kept flying the old ascent before checking inventory");
        call(run,"choose");check(state(run)!=State.ARM && state(run)!=State.FLY && state(run)!=State.CRUISE,"empty inventory armed a route");
        blocks.clear();stock(Items.STONE);
        System.out.println("EMPTY_BAG_FLIGHT_OK unfunded replacement and ascent stop before movement");
    }
    static void nearbyWorkSpeed()throws Exception{
        blocks.clear();stock(Items.STONE,Items.DIRT,Items.QUARTZ_BRICKS);move(new Vec3(0,241.3,.5));
        var types=List.of(Blocks.STONE,Blocks.DIRT,Blocks.QUARTZ_BRICKS);
        double[] speeds=new double[4];int k=0;
        try{
            for(int scenario=0;scenario<4;scenario++){
                var cells=new LinkedHashMap<BlockPos,BlockState>();var far=new BlockPos(40,240,0);
                cells.put(far,Blocks.STONE.defaultBlockState());
                int n=scenario==0?0:scenario==1?3:9;
                for(int i=0;i<n;i++)cells.put(new BlockPos((scenario==3?-4:2)+i/3,240,i%3-1),types.get(i%3).defaultBlockState());
                set(mount,"deltaMovement",new Vec3(.24,0,0));
                var run=run(cells,false,State.CRUISE);set(run,"workY",241.3);
                var f=(GhastFlight)get(run,"flight");f.route(List.of(new Vec3(30,241.3,.5)));call(run,"cruise",gear);speeds[k++]=f.speedLimit;
                if(scenario==3){
                    double initial=f.speedLimit;
                    for(int t=1;t<=4;t++){set(run,"ticks",t);call(run,"cruise",gear);}
                    check(f.speedLimit<=initial,"delayed placement confirmation increased the rear backlog speed");
                    for(var p:List.copyOf(current(run).keySet()))if(!p.equals(far))acknowledged(run,p);
                    double prior=f.speedLimit;
                    for(int t=5;t<=20;t++){
                        set(run,"ticks",t);call(run,"cruise",gear);
                        check(f.speedLimit>=prior && f.speedLimit-prior<=.0250001,"cleared work caused a throttle jump");
                        prior=f.speedLimit;
                    }
                    check(f.speedLimit==.34,"cleared local work did not recover normal cruise speed");
                }
            }
            check(speeds[0]==.34 && speeds[1]==.34 && speeds[2]>speeds[3] && speeds[3]<.34,"directional speed budgets "+Arrays.toString(speeds));
            System.out.println("LOCAL_PLACEMENT_PACE_OK empty/sparse/front/rear "+Arrays.toString(speeds)+" cleared=0.34");
        }finally{set(mount,"deltaMovement",Vec3.ZERO);blocks.clear();stock(Items.STONE);}
    }
    @SuppressWarnings("unchecked")
    static void coastRepair()throws Exception{
        blocks.clear();stock(Items.STONE);move(new Vec3(0,241.3,.5));
        var p=new BlockPos(2,240,0);var far=new BlockPos(22,240,0);var stone=Blocks.STONE.defaultBlockState();
        var run=run(Map.of(p,stone,far,stone),false,State.CRUISE);set(run,"routeRound",0);call(run,"windowDemand");
        var f=(GhastFlight)get(run,"flight");f.route(List.of(new Vec3(20,241.3,.5)));
        set(run,"stop",((List<?>)get(run,"route")).size());
        ((Set<BlockPos>)get(run,"missed")).add(p);set(mount,"deltaMovement",new Vec3(.18,0,0));set(run,"ticks",170);
        try{
            check((boolean)call(run,"planMissed",false) && state(run)==State.PRINT && p.equals(get(run,"retryTarget"))
                && (int)get(run,"lastProgress")==170,"an in-range ordinary repair waited for a complete stop or inherited a stale timeout");
        }finally{set(mount,"deltaMovement",Vec3.ZERO);blocks.clear();}
    }

    @SuppressWarnings("unchecked")
    static void clusteredRepair()throws Exception{
        blocks.clear();stock(Items.STONE);move(new Vec3(-6,241.3,.5));var cells=new LinkedHashMap<BlockPos,BlockState>();
        var stone=Blocks.STONE.defaultBlockState();for(int x=0;x<=26;x++)cells.put(new BlockPos(x,240,0),stone);
        var a=new BlockPos(2,240,0);var b=new BlockPos(3,240,0);var last=new BlockPos(26,240,0);
        var r=run(cells,false,State.ARM);set(r,"routeRound",0);call(r,"windowDemand");call(r,"beginRoute");
        var f=(GhastFlight)get(r,"flight");var original=f.goal();
        for(var p:cells.keySet())if(!Set.of(a,b,last).contains(p))acknowledged(r,p);
        call(r,"prune");move(new Vec3(13,241.3,.5));set(r,"ticks",5);call(r,"cruise",gear);
        check(state(r)==State.FLY,"adjacent missed windows waited for a later sweep");call(r,"prepareRepairRoute");
        var anchor=(BlockPos)get(r,"liveTarget");var second=anchor.equals(a)?b:a;var stand=f.goal();
        move(stand);check(client.player.getEyePosition().distanceTo(Vec3.atCenterOf(second))<client.player.blockInteractionRange()-.35,"same detour did not cover both gaps");
        acknowledged(r,anchor);set(r,"ticks",10);call(r,"cruise",gear);
        check(second.equals(get(r,"liveTarget")) && stand.equals(f.goal()),"confirming one gap triggered another flight for its neighbor");
        acknowledged(r,second);set(r,"ticks",15);call(r,"cruise",gear);
        check(original.equals(f.goal()) && current(r).keySet().equals(Set.of(last)),"grouped repair did not rejoin the original leg");
        System.out.println("CLUSTERED_REPAIR_OK two passed cells, one range-edge detour");
    }
    @SuppressWarnings("unchecked")
    static void cornerSpeed()throws Exception{
        var bend=new LayerRoute.Point(.5,.5);var onward=new LayerRoute.Point(.5,20.5);
        var far=new BlockPos(0,240,20);var edge=new BlockPos(5,240,0);var stone=Blocks.STONE.defaultBlockState();
        try{
            for(var variant:List.of("open","wall","edge")){
                blocks.clear();stock(Items.STONE);move(new Vec3(-10,241.3,.5));
                var cells=new LinkedHashMap<BlockPos,BlockState>();cells.put(far,stone);if(variant.equals("edge"))cells.put(edge,stone);
                var run=run(cells,false,State.CRUISE);set(run,"routeRound",0);call(run,"windowDemand");
                var work=get(run,"workRoute");var batches=(List<List<BlockPos>>)get(work,"batches");
                batches.clear();batches.add(List.of());batches.add(List.copyOf(cells.keySet()));
                var raised=(List<Boolean>)get(work,"raised");raised.clear();raised.add(false);raised.add(false);
                for(var p:cells.keySet())((Map<BlockPos,Integer>)get(work,"owners")).put(p,1);
                set(run,"route",List.of(bend,onward));set(run,"activeLeg",0);set(run,"stop",1);set(run,"ticks",1);set(run,"workY",241.3);
                var flight=(GhastFlight)get(run,"flight");var apex=new Vec3(bend.x(),241.3,bend.z());flight.route(List.of(apex));
                if(variant.equals("wall"))flight.cornerRoom=.75;
                set(mount,"deltaMovement",new Vec3(.30,0,0));move(apex.add(-4.2,0,0));call(run,"cruise",gear);
                if(variant.equals("open"))check(flight.speedLimit==.34 && flight.goal().equals(apex),"an open right angle braked on approach");
                move(apex.add(-.6,0,0));call(run,"cruise",gear);
                if(variant.equals("open")){
                    check((int)get(run,"activeLeg")==1 && flight.goal().z==onward.z() && apex.equals(flight.passStart) && current(run).containsKey(far),
                        "an open funded bend waited for the exact waypoint or skipped its downstream work");
                }else check((int)get(run,"activeLeg")==0 && flight.speedLimit<.1 && !flight.stopAtGoal && current(run).size()==cells.size(),
                    variant+" failed to protect the bend or its last placement window, speed="+flight.speedLimit);
            }
        }finally{set(mount,"deltaMovement",Vec3.ZERO);move(new Vec3(0,241.8,0));}
        System.out.println("ADAPTIVE_CORNER_OK open right angle holds cruise speed and switches early; limited clearance and a grazing cell slow the same turn");
    }
    static void materialProgress()throws Exception{
        blocks.clear();stock(Items.STONE);var stone=Blocks.STONE.defaultBlockState();
        var below=new BlockPos(0,239,0);var placed=new BlockPos(0,240,0);var needed=new BlockPos(1,240,0);var future=new BlockPos(2,241,0);
        var wanted=new LinkedHashMap<BlockPos,BlockState>();for(var pos:List.of(below,placed,needed,future))wanted.put(pos,stone);
        var run=run(wanted,false,State.CHOOSE);set(run,"layer",240);blocks.put(placed,stone);
        var costs=new HashMap<BlockPos,Map<Item,Long>>();var observed=new HashMap<BlockPos,BlockState>();
        for(var pos:wanted.keySet()){costs.put(pos,pos.equals(placed)?Map.of():Map.of(Items.STONE,1L));observed.put(pos,pos.equals(placed)?stone:Blocks.AIR.defaultBlockState());}
        set(get(run,"plan"),"cachedCosts",costs);set(get(run,"plan"),"observedStates",observed);
        var data=new BuildProjectData(Files.createTempDirectory("material-progress").resolve("projects.json"));
        var project=data.create("partly-built","a".repeat(24)+"/"+UUID.randomUUID(),"minecraft:overworld","fixture",new com.google.gson.JsonObject(),"b".repeat(64),"");
        var oldData=field(BuildProjects.class,"data").get(null);var oldId=field(BuildProjects.class,"runningId").get(null);
        var oldRun=field(GhastBuilder.class,"instance").get(null);var oldRunning=field(GhastBuilder.class,"running").get(null);
        try{
            field(BuildProjects.class,"data").set(null,data);field(BuildProjects.class,"runningId").set(null,project.id());
            field(GhastBuilder.class,"instance").set(null,run);field(GhastBuilder.class,"running").set(null,true);
            var demand=GhastBuilder.materialDemand(project.id());
            check(demand!=null&&demand.equals(Map.of("minecraft:stone",2L)),"material display charged already built blocks or lower gaps during upward construction");
            blocks.put(needed,stone);client.player.tickCount+=20;
            check(GhastBuilder.materialDemand(project.id()).equals(Map.of("minecraft:stone",2L)),"client prediction changed the cached demand before a server echo");
            GhastBuilder.blockEcho(needed,stone);
            check(GhastBuilder.materialDemand(project.id()).equals(Map.of("minecraft:stone",1L)),"material display did not follow real placement progress");
            blocks.remove(needed);GhastBuilder.blockEcho(needed,Blocks.AIR.defaultBlockState());
            check(GhastBuilder.materialDemand(project.id()).equals(Map.of("minecraft:stone",2L)),"server rollback did not restore cached material demand");
            blocks.put(needed,stone);GhastBuilder.blockEcho(needed,stone);
            ledger(run).defer(below,stone.toString(),"等待上层支撑",false);client.player.tickCount+=20;
            check(GhastBuilder.materialDemand(project.id()).equals(Map.of("minecraft:stone",2L)),"lower pending work vanished from the material list");
            ledger(run).defer(below,stone.toString(),"已补试",true);client.player.tickCount+=20;
            check(GhastBuilder.materialDemand(project.id()).equals(Map.of("minecraft:stone",1L)),"finalized lower gap was charged again");
            check(GhastBuilder.materialDemand("another-project")==null,"material display crossed project boundaries");
        }finally{
            field(GhastBuilder.class,"instance").set(null,oldRun);field(GhastBuilder.class,"running").set(null,oldRunning);
            field(BuildProjects.class,"data").set(null,oldData);field(BuildProjects.class,"runningId").set(null,oldId);blocks.clear();
        }
    }
    static void materialQueueHandoff()throws Exception{
        var previous=field(BuildProjects.class,"materialWork").get(null);var work=(BuildMaterialWork)memory.allocateInstance(BuildMaterialWork.class);set(work,"reserved",true);
        var previousData=field(BuildProjects.class,"data").get(null);var previousId=field(BuildProjects.class,"runningId").get(null);
        var run=run(Map.of(new BlockPos(0,240,0),Blocks.STONE.defaultBlockState()),false,State.CHOOSE);var coordinator=get(run,"stock");
        try{
            field(BuildProjects.class,"materialWork").set(null,work);
            check((boolean)call(coordinator,"waitForMaterialWork")&&get(run,"supply")==null,"construction submitted a new order while another project's material queue owned the robot");
            check((int)get(get(run,"printer"),"pauses")>0&&get(run,"status").toString().contains("其他工程"),"material handoff did not stop printing or explain the wait");
            var original=(GhastSupply)memory.allocateInstance(GhastSupply.class);set(original,"submitted",true);set(run,"supply",original);
            check(!(boolean)call(coordinator,"waitForMaterialWork")&&get(run,"supply")==original,"material queue interrupted or replaced the original submitted withdrawal");
            set(run,"supply",null);set(work,"reserved",false);check(!(boolean)call(coordinator,"waitForMaterialWork"),"released material queue continued to block construction");
            var data=new BuildProjectData(Files.createTempDirectory("deleted-order").resolve("projects.json"));var p=data.create("deleted","a".repeat(24)+"/"+UUID.randomUUID(),"minecraft:overworld","fixture",new com.google.gson.JsonObject(),"b".repeat(64),"");
            var link=new com.google.gson.JsonObject();link.addProperty("deleted",true);data.shared(p.id(),link);field(BuildProjects.class,"data").set(null,data);field(BuildProjects.class,"runningId").set(null,p.id());
            set(original,"ready",true);set(original,"stage","check");set(run,"supply",original);
            try{call(coordinator,"supplyAtAnchor");throw new AssertionError("remote deletion cleared a still-pending original order");}catch(IllegalStateException expected){check(get(run,"supply")==original,"pending order was replaced during remote deletion");}
            var plan=get(run,"plan");set(original,"submitted",false);call(coordinator,"supplyAtAnchor");
            check(get(run,"supply")==null&&get(run,"plan")==plan,"settled deleted building started another order or resumed planning");
        }finally{field(BuildProjects.class,"materialWork").set(null,previous);field(BuildProjects.class,"data").set(null,previousData);field(BuildProjects.class,"runningId").set(null,previousId);}
        System.out.println("MATERIAL_HANDOFF_OK external craft queue yields construction, preserves original withdrawals and releases robot ownership");
    }
}
