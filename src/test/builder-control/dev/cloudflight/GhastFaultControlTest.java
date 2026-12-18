package dev.cloudflight;

import static dev.cloudflight.GhastBuilderControlTest.*;
import static dev.cloudflight.building.BuildFaultLevel.*;
import com.google.gson.JsonParser;
import dev.cloudflight.building.*;
import dev.cloudflight.building.GhastBuildMachine.State;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;

final class GhastFaultControlTest {
    static final BlockPos cell=new BlockPos(0,240,0),other=cell.east(6);
    static final BlockState stone=Blocks.STONE.defaultBlockState();
    static void runAll()throws Exception{
        var origin=mount.position();blocks.clear();stock(Items.STONE);
        try{anchor();cellFaults();height();cruiseFallback();chunkWait();emptySupply();safety();}
        finally{blocks.clear();stock(Items.STONE);move(origin);}
        System.out.println("BUILD_FAULT_CONTRACT_OK anchor, clearance, changing scene, blocked exits, height, cruise fallback/restore, chunk hover, local retry and hard stops");
    }
    static long events(String type,BuildFaultLevel level)throws Exception{
        journal.flush();
        long[] count={0};
        JournalEvents.read(journal.directory(),0,row->{
            if(type.equals(row.type())){
                var event=JsonParser.parseString(row.data()).getAsJsonObject();
                check(event.get("faultLevel").getAsString().equals(level.name()),"wrong fault level: "+event);count[0]++;
            }
            return true;
        });
        return count[0];
    }
    static void anchor()throws Exception{
        var run=run(Map.of(other,stone),false,State.CHOOSE);call(run,"transition","back","fixture");call(run,"transition","supply","fixture");
        var order=(GhastSupply)memory.allocateInstance(GhastSupply.class);set(order,"submitted",true);set(order,"requestId","original");set(run,"supply",order);
        set(run,"supplyLayer",240);set(run,"supplyPosition",mount.position().add(.5,0,0));set(run,"stop",3);set(run,"reconciling",true);
        call(run,"checkSupplyPosition");call(run,"checkSupplyPosition");
        check(get(run,"supplyPosition").equals(mount.position()) && (int)get(run,"stop")==0 && order.pending() && get(run,"supply")==order
            && "original".equals(get(order,"requestId")) && events("supply_anchor_drifted",LOCAL_RECOVER)==1,"drift changed original order or reused its route");
        set(run,"supplyLayer",239);set(run,"stop",3);call(run,"checkSupplyPosition");
        check((int)get(run,"supplyLayer")==240 && (int)get(run,"stop")==0,"changed layer retained old print anchor");
        set(run,"reconciling",false);set(order,"stage","check");set(order,"ready",true);
        try{call(run,"supply");throw new AssertionError("left anchor with unresolved order");}
        catch(IllegalStateException failure){check(order.pending()&&get(run,"supply")==order&&GhastRecovery.level(failure,true)==FATAL_PAUSE,"unresolved original lost");}
        set(order,"submitted",false);call(run,"supply");check(state(run)==State.ARM,"settled supply did not return to driver");
        set(run,"routeRound",0);call(run,"beginRoute");check(state(run)==State.FLY && ((GhastFlight)get(run,"flight")).goal()!=null,"drift skipped replanning");
    }
    static void searchResult(GhastBuilder run,BlockPos target,GhastHorizontalRoute.Outcome outcome)throws Exception{
        var search=new GhastHorizontalRoute.Search(mount.position(),Vec3.atCenterOf(target),new AABB(target).inflate(16),4);
        set(search,"outcome",outcome);set(run,"repairTarget",target);set(run,"repairSearch",search);call(run,"prepareRepairRoute");
    }
    static void cellFaults()throws Exception{
        move(new Vec3(.5,240.6,.5));var cells=Map.of(cell,stone,other,stone);
        var run=run(cells,false,State.FLY);set(run,"finishingLayer",true);set(run,"clearanceRaises",2);
        check((boolean)call(run,"raiseForPlacement",gear) && (int)get(run,"clearanceRaises")==0 && current(run).keySet().equals(Set.of(other))
            && ledger(run).excluded(cell) && other.equals(get(run,"repairTarget")) && events("placement_clearance_deferred",CELL_DEFER)==1,"clearance blocked unrelated target");
        move(new Vec3(0,241.3,0));var scene=run(cells,false,State.FLY);set(scene,"age",201);set(scene,"finishingLayer",true);
        searchResult(scene,cell,GhastHorizontalRoute.Outcome.SCENE_CHANGED);
        check(ledger(scene).excluded(cell) && other.equals(get(scene,"repairTarget")),"unstable cell stopped the batch");
        var exits=run(cells,false,State.FLY);set(exits,"finishingLayer",true);((GhastFlight)get(exits,"flight")).clear=false;
        searchResult(exits,cell,GhastHorizontalRoute.Outcome.START_BLOCKED);
        check(ledger(exits).failed(cell) && ((Map<?,?>)get(exits,"blockedStarts")).containsKey(cell) && other.equals(get(exits,"repairTarget")),"single dead end condemned the batch");
        ((GhastFlight)get(exits,"flight")).clear=true;
        for(int attempt=0;attempt<105 && other.equals(get(exits,"repairTarget"));attempt++)call(exits,"prepareRepairRoute");
        check(other.equals(get(exits,"retryTarget")),"reachable peer never received an approach");
        move(mount.position().add(2,0,0));acknowledged(exits,other);call(exits,"prune");call(exits,"nextStop");
        check((long)get(exits,"confirmed")==1 && cell.equals(get(exits,"repairTarget")) && !ledger(exits).excluded(cell),"reachable peer did not progress or new origin could not reopen the dead end");
        blocks.clear();var sealed=run(cells,false,State.FLY);set(sealed,"finishingLayer",true);((GhastFlight)get(sealed,"flight")).clear=false;
        searchResult(sealed,cell,GhastHorizontalRoute.Outcome.START_BLOCKED);
        try{searchResult(sealed,other,GhastHorizontalRoute.Outcome.START_BLOCKED);throw new AssertionError("all blocked exits advanced a layer");}
        catch(IllegalStateException failure){check(failure.getMessage().contains("没有可执行的出口") && (int)get(sealed,"layer")==240 && current(sealed).keySet().equals(cells.keySet())
            && ledger(sealed).entries().stream().allMatch(entry->entry.state().equals("route_pending")),"blocked frontier was not recoverable");}
    }
    static void height()throws Exception{
        move(new Vec3(0,239,0));var run=run(Map.of(other,stone),false,State.ARM);call(run,"beginRoute");
        check(state(run)==State.FLY && (boolean)get(run,"enteringLayer") && !(boolean)get(run,"finishingLayer") && events("layer_height_calibration",LOCAL_RECOVER)==1,"late pass skipped vertical entry");
        try{call(run,"beginRoute");throw new AssertionError("unbounded height calibration");}
        catch(IllegalStateException failure){check(failure.getMessage().contains("不能跳层")&&current(run).containsKey(other),"unconfirmed height lost frontier");}
        var ceiling=run(Map.of(other,stone),false,State.ARM);((GhastFlight)get(ceiling,"flight")).clear=false;
        try{call(ceiling,"beginRoute");throw new AssertionError("entered a blocked ceiling");}
        catch(IllegalStateException failure){check(!((boolean)get(ceiling,"enteringLayer")) && !(boolean)get(ceiling,"finishingLayer"),"blocked ceiling accepted");}
    }
    static void cruiseFallback()throws Exception{
        move(new Vec3(0,241.3,0));var run=run(Map.of(cell,stone,other,stone),false,State.CRUISE);set(run,"routeRound",1);
        var collision=GhastFlight.blocked();
        call(run,"recoverFlight",collision,gear);check((boolean)call(run,"effectiveContinuous"),"first collision disabled cruise");
        call(run,"transition","arm","fixture");call(run,"transition","cruise","fixture");call(run,"recoverFlight",collision,gear);
        check(state(run)==State.RECOVER_FLIGHT && !(boolean)call(run,"effectiveContinuous") && (boolean)get(run,"continuous") && events("cruise_degraded_to_stationary",LOCAL_RECOVER)==1,"two collisions did not degrade");
        call(run,"transition","arm","fixture");call(run,"beginRoute");check(state(run)==State.FLY && !((boolean)get(get(run,"workRoute"),"sweeping")),"fallback planned moving print");
        blocks.put(cell,stone);call(run,"prune");call(run,"resetBatchRoute",false);check(!(boolean)call(run,"effectiveContinuous"),"prediction restored cruise");
        acknowledged(run,cell);call(run,"prune");check(!(boolean)call(run,"effectiveContinuous"),"echo restored cruise mid-batch");
        call(run,"resetBatchRoute",false);check(!(boolean)call(run,"effectiveContinuous"),"same-batch replan restored cruise");
        call(run,"advanceLayer",241);check((boolean)call(run,"effectiveContinuous") && events("cruise_restored",LOCAL_RECOVER)==1,"new work did not restore after server progress");
        check(GhastRecovery.level(collision,true)==FATAL_PAUSE,"transient bypassed original order gate");blocks.clear();
        var stalled=run(Map.of(cell,stone),false,State.CRUISE);set(stalled,"workY",mount.getY());
        for(int attempt=1;attempt<=3;attempt++){
            set(stalled,"ticks",100*attempt);set(stalled,"localVisibleSince",100*attempt-50);call(stalled,"cruise",gear);
            if(attempt<3){check(state(stalled)==State.SETTLE,"placement retries did not stop first");call(stalled,"transition","cruise","retry");}
        }
        check(!(boolean)call(stalled,"effectiveContinuous") && state(stalled)==State.CHOOSE && current(stalled).containsKey(cell),"repeated placement failure discarded target instead of parking");
    }
    static void emptySupply()throws Exception{
        var run=run(Map.of(cell,stone,other,stone),false,State.CHOOSE);call(run,"transition","back","fixture");call(run,"transition","supply","fixture");
        set(run,"supplyPosition",mount.position());set(run,"supplyLayer",240);
        acknowledged(run,cell);set(get(run,"plan"),"obstructed",Set.of(other));
        var receipt=(GhastSupply)memory.allocateInstance(GhastSupply.class);set(receipt,"stage","check");set(receipt,"ready",true);set(run,"supply",receipt);
        call(run,"supply");check(state(run)==State.CHOOSE && current(run).isEmpty() && (long)get(run,"confirmed")==1 && ledger(run).excluded(other)
            && get(run,"supply")==null && events("supply_targets_reviewed",LOCAL_RECOVER)>0,"empty refill did not prune confirmed vs obstructed work");blocks.clear();
        var pot=run(Map.of(cell,Blocks.POTTED_DANDELION.defaultBlockState()),true,State.CHOOSE);
        call(pot,"transition","back","fixture");call(pot,"transition","supply","fixture");
        check((boolean)call(pot,"reviewSupplyTargets",Map.of()) && state(pot)==State.CHOOSE && current(pot).isEmpty()
            && ledger(pot).failed(cell) && ledger(pot).entries().getFirst().reason().contains("人工放置"),"composite ingredients are not a placeable item at the supply anchor");
    }
    static void chunkWait()throws Exception{
        var run=run(Map.of(cell,stone),false,State.FLY);set(run,"repairTarget",cell);set(run,"age",500);
        var loaded=field(GhastPlacementTest.class,"chunksLoaded");loaded.setBoolean(null,false);
        try{call(run,"prepareRepairRoute");set(run,"age",699);call(run,"prepareRepairRoute");
            set(run,"age",700);try{call(run,"prepareRepairRoute");throw new AssertionError("chunk wait was unbounded");}
            catch(IllegalStateException failure){check(GhastRecovery.level(failure,false)==LOCAL_RECOVER && current(run).containsKey(cell) && ledger(run).entries().isEmpty(),"chunk wait lost batch");}
        }finally{loaded.setBoolean(null,true);}
    }
    static final class TestMount extends HappyGhast {
        TestMount(){super(null,null);}
        public int getId(){return 1;}
        public float getHealth(){return 20;}
        public double getAttributeValue(Holder<Attribute> attribute){return 20;}
        public boolean isInWall(){return false;}
        public boolean isOnFire(){return false;}
        public boolean isNoAi(){return false;}
    }
    static void safety()throws Exception{
        var run=run(Map.of(other,stone),false,State.ARM);set(run,"observedMount",memory.allocateInstance(TestMount.class));set(run,"mountHealth",20f);
        set(run,"age",140);call(run,"localTimeout",160,"fixture timeout",true);call(run,"localTimeout",160,"fixture timeout",true);
        check(((GhastFlight)get(run,"flight")).mounts==1 && events("local_recovery_retry",LOCAL_RECOVER)==1,"local retry was not one-shot");
        set(run,"age",181);try{call(run,"localTimeout",160,"fixture timeout",true);throw new AssertionError("second timeout recovered");}
        catch(IllegalStateException failure){check(GhastRecovery.level(failure,false)==FATAL_PAUSE,"exhausted retry softened");}
        set(run,"mountWasHurt",true);set(run,"retriedLocal",false);
        try{call(run,"localTimeout",160,"fixture timeout",true);throw new AssertionError("hurt mount retried");}
        catch(IllegalStateException failure){check(failure.getMessage().contains("乐魂受伤") && ((GhastFlight)get(run,"flight")).mounts==1 && GhastRecovery.level(failure,false)==FATAL_PAUSE,"damage did not preempt retry: "+failure);}
        var warning=field(BuildProjects.class,"problem");warning.set(null,"断点写入失败");
        try{call(run,"checkPersistence");throw new AssertionError("ignored checkpoint warning");}
        catch(IllegalStateException failure){check(failure.getMessage().equals("断点写入失败") && GhastRecovery.level(failure,false)==FATAL_PAUSE,"write failure was retried");}
        finally{warning.set(null,"");}
        var plan=get(run,"plan");set(plan,"sourceChunks",Map.of(0L,List.of(other)));
        @SuppressWarnings("unchecked")var boxes=(List<AABB>)get(plan,"boxes");
        try{call(plan,"checkOtherBounds",List.of(new BuildZoneGrid.NamedBounds("测试投影",boxes.getFirst())));throw new AssertionError("new overlapping projection treated as a cell fault");}
        catch(IllegalStateException failure){check(failure.getMessage().contains("重叠投影") && GhastRecovery.level(failure,false)==FATAL_PAUSE,"overlap was retried: "+failure);}
    }
}
