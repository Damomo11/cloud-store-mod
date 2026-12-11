package dev.cloudflight;

import dev.cloudflight.building.GhastBuildMachine;
import dev.cloudflight.building.GhastBuildMachine.State;
import dev.cloudflight.building.BuildFaultLevel;
import dev.cloudflight.building.GhastRecovery;
import java.time.Instant;
import java.util.*;

public final class GhastBuildMachineTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long clock=System.nanoTime()+10_000_000;
    private static Map<String,Object> move(GhastBuildMachine m,State next,boolean pending){clock+=100_000_000;return m.move(next,pending,"fixture",Instant.parse("2026-12-05T00:00:00Z"),clock);}
    public static void main(String[] args){
        var m=new GhastBuildMachine();
        try{move(m,State.PRINT,false);throw new AssertionError("unplanned printing allowed");}catch(IllegalStateException expected){check(m.state()==State.IDLE,"rejected edge mutated state");}
        for(var s:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE,State.BACK,State.SUPPLY))move(m,s,false);
        for(var s:State.values())if(!Set.of(State.SCAN,State.PROJECTION,State.BACK,State.SUPPLY,State.PAUSED).contains(s))
            check(!m.canMove(s,true),"pending order allowed "+s);
        check(!m.prints(true,true),"pending receipt allowed printer");
        move(m,State.PACKING,false);move(m,State.SUPPLY,false);move(m,State.ARM,false);move(m,State.CRUISE,false);
        check(m.prints(true,false)&&!m.prints(false,false),"continuous permission mismatch");
        for(var s:List.of(State.SETTLE,State.UNPACK,State.CRUISE,State.RECOVER_FLIGHT,State.ARM,State.FLY,State.CHOOSE,State.ARM,State.FLY,State.PRINT,State.PROJECTION,State.CHOOSE,State.VERIFY,State.COMPLETE))move(m,s,false);
        check(!m.prints(true,false)&&!m.canMove(State.PRINT,false),"completed project restarted without a fresh run");
        var blockedStop=new GhastBuildMachine();
        for(var state:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE,State.ARM,State.FLY))move(blockedStop,state,false);
        for(int i=0;i<4;i++)move(blockedStop,State.FLY,false);
        for(var edge:List.of(State.BACK,State.SETTLE)){
            var flight=new GhastBuildMachine();
            for(var step:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE,State.ARM,State.FLY))move(flight,step,false);
            try{move(flight,edge,true);throw new AssertionError("unresolved original crossed FLY → "+edge);}
            catch(IllegalStateException failure){check(flight.state()==State.FLY && GhastRecovery.level(failure,true)==BuildFaultLevel.FATAL_PAUSE,"pending edge did not fail closed");}
            move(flight,edge,false);check(flight.state()==edge,"safe convergence edge rejected: "+edge);
        }
        check(!blockedStop.canMove(State.CRUISE,true)&&!blockedStop.canMove(State.CONFIRM,true),"skipping a blocked stop bypassed an unresolved order");
        move(blockedStop,State.CRUISE,false);check(blockedStop.prints(true,false),"four blocked local stops prevented continuing the remaining route");
        move(blockedStop,State.FLY,false);move(blockedStop,State.CONFIRM,false);
        check(!blockedStop.prints(true,false),"last waypoint kept printing instead of waiting for server confirmation");
        for(var refillFrom:List.of(State.SETTLE,State.PRINT)) {
            var fullBag=new GhastBuildMachine();
            for(var state:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE,State.ARM,State.CRUISE))move(fullBag,state,false);
            move(fullBag,refillFrom,false);
            check(!fullBag.canMove(State.PACKING,true),"full backpack bypassed the pending order lock");
            move(fullBag,State.PACKING,false);
            check(!fullBag.prints(true,false),"printer stayed active while opening a storage box");
            for(var state:List.of(State.CHOOSE,State.ARM,State.CRUISE,State.SETTLE,State.UNPACK,State.CRUISE))move(fullBag,state,false);
            check(fullBag.prints(true,false),"a full backpack could not return to printing after pack and unpack");
        }
        var workBatch=new GhastBuildMachine();
        for(var state:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE,State.ARM,State.CRUISE,State.SETTLE,State.PACKING,State.UNPACK,State.PACKING,State.UNPACK)){
            move(workBatch,state,false);
            if(state==State.UNPACK||state==State.PACKING)check(!workBatch.prints(true,false),"printer ran before the mixed box batch was reconciled");
        }
        move(workBatch,State.CRUISE,false);check(workBatch.prints(true,false),"route did not resume after a whole material batch");
        var paused=new GhastBuildMachine();move(paused,State.SCAN,true);move(paused,State.BACK,true);move(paused,State.SUPPLY,true);
        var e=move(paused,State.PAUSED,true);check(e.get("fromState").equals("supply")&&(long)e.get("stateElapsedMs")==100,"transition evidence lost prior state or monotonic duration");
        check(!paused.canMove(State.CRUISE,false),"resume skipped reconciliation/rescan");move(paused,State.BACK,true);move(paused,State.SUPPLY,true);move(paused,State.SCAN,false);
        check(paused.snapshot().get("state").equals("scan")&&(long)paused.snapshot().get("sequence")==7,"checkpoint does not describe actual machine");
        for(var resolved:List.of(State.CHOOSE,State.CONFIRM)){
            var lastItem=new GhastBuildMachine();
            for(var state:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE,State.ARM,State.CRUISE,State.SETTLE,State.BACK,State.SUPPLY))move(lastItem,state,false);
            check(!lastItem.canMove(resolved,true),"a late placement echo bypassed an unresolved delivery");
            move(lastItem,resolved,false);
            check(!lastItem.prints(true,false),"closing a layer kept the printer active");
            if(resolved==State.CONFIRM)move(lastItem,State.CHOOSE,false);
            move(lastItem,State.ARM,false);move(lastItem,State.CRUISE,false);
            move(lastItem,State.CONFIRM,false);move(lastItem,State.CHOOSE,false);
        }
        var retryRefill=new GhastBuildMachine();
        for(var state:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE,State.ARM,State.FLY,State.FLY))move(retryRefill,state,false);
        check(retryRefill.canMove(State.BACK,false) && !retryRefill.canMove(State.BACK,true) && !retryRefill.canMove(State.SUPPLY,false),"retry refill bypassed the stationary back or original-order gate");
        for(var state:List.of(State.CHOOSE,State.BACK,State.SUPPLY))move(retryRefill,state,false);
        check(!retryRefill.canMove(State.ARM,true),"retry refill resumed before original receipt reconciliation");
        for(var state:List.of(State.ARM,State.FLY,State.CRUISE,State.CONFIRM,State.CHOOSE))move(retryRefill,state,false);
        check(!retryRefill.prints(true,false),"cached retry completion kept printing while choosing the next upper layer");
        var replan=new GhastBuildMachine();
        for(var state:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE))move(replan,state,false);
        var repeated=move(replan,State.CHOOSE,false);
        check(repeated.get("fromState").equals("choose")&&repeated.get("phase").equals("choose")&&replan.state()==State.CHOOSE,
            "deferring an unsupported remainder could not return to planning");
        long sequence=(long)replan.snapshot().get("sequence");
        try{move(replan,State.CHOOSE,true);throw new AssertionError("same-state planning bypassed an unresolved order");}
        catch(IllegalStateException expected){check(replan.state()==State.CHOOSE&&(long)replan.snapshot().get("sequence")==sequence,"rejected pending-order replan changed the machine");}
        check(!replan.canMove(State.PRINT,false),"planning directly enabled the printer");
        var transit=new GhastBuildMachine();
        for(var state:List.of(State.SCAN,State.BACK,State.PREFLIGHT,State.CHOOSE,State.CONFIRM))move(transit,state,false);
        check(!transit.canMove(State.ZONE_TRANSIT,true),"confirmation bypassed the original order during transit");
        move(transit,State.ZONE_TRANSIT,false);
        check(!transit.prints(true,false) && !transit.canMove(State.ARM,false),"transit could print or skip zone scanning");
        move(transit,State.CHOOSE,false);
        try{State.read("unknown_from_newer_version");throw new AssertionError("unknown state silently accepted");}catch(IllegalStateException expected){}
        System.out.println("Passed actual construction machine: illegal edges, normal layered work, boxed refill, collision recovery, projection repair, receipt lock, pause/resume and immutable completion");
    }
}
