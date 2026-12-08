package dev.cloudflight;

import dev.cloudflight.building.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;

public final class GhastConstructionFrontierTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static NavigableMap<Integer,Map<BlockPos,BlockState>> remaining(int... layers){
        var rows=new TreeMap<Integer,Map<BlockPos,BlockState>>();
        for(int y:layers){var p=new BlockPos(0,y,0);rows.put(y,Map.of(p,Blocks.STONE.defaultBlockState()));}
        return rows;
    }
    public static void main(String[] args){
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        check(GhastProjectionPlan.startingLayer(remaining(218,219,220),Integer.MIN_VALUE).orElseThrow()==218,"fresh schematic did not start at its lowest unbuilt layer");
        check(GhastProjectionPlan.startingLayer(remaining(218,238,239,240),239).orElseThrow()==239,"half-built handoff went back to lower isolated gaps");
        check(GhastProjectionPlan.startingLayer(remaining(218,240,241),239).orElseThrow()==240,"finished highest built layer did not advance to the next unfinished layer");
        check(GhastProjectionPlan.startingLayer(remaining(218,238),240).isEmpty(),"only lower gaps restarted ordinary downward construction");
        check(GhastProjectionPlan.startingLayer(remaining(-40,-39),Integer.MIN_VALUE).orElseThrow()==-40,"negative-height fresh build selected a player or origin height");
        check(GhastProjectionPlan.startingLayer(remaining(),240).isEmpty(),"finished projection created an empty work layer");

        // Captured 0.10.64: stayed at239.46 while entire239/240 rows were deferred.
        var at=new Vec3(-78955,239.4608715980353,-37773);
        var entry=GhastFlight.heightTarget(at,241.8);
        check(entry!=null && entry.x==at.x && entry.z==at.z && entry.y==241.8,"new-layer entry cut diagonally through the existing wall");
        var body=new AABB(at.x-.7,at.y,at.z-.7,at.x+.7,at.y+1.4,at.z+.7);
        var wall=new AABB(at.x+2,238,at.z-1,at.x+3,240.5,at.z+1);
        var dest=new Vec3(at.x+8,241.8,at.z);
        check(body.expandTowards(dest.subtract(at)).intersects(wall),"captured old-height swept box did not reproduce a blocked direct approach");
        var raised=body.move(entry.subtract(at));
        check(!body.expandTowards(entry.subtract(at)).intersects(wall)
            && !raised.expandTowards(dest.subtract(entry)).intersects(wall),"rise-then-horizontal approach did not clear the wall");
        var ceiling=new AABB(at.x-.8,242,at.z-.8,at.x+.8,243,at.z+.8);
        check(body.expandTowards(entry.subtract(at)).intersects(ceiling),"vertical entry test lost the real obstruction check");
        check(GhastFlight.heightTarget(new Vec3(0,241.61,0),241.8)==null,"arrival tolerance inserted another unnecessary height stop");
        check(GhastFlight.heightTarget(new Vec3(0,241.59,0),241.8)!=null,"route checks started below the checked entry plane");

        var lower=new BlockPos(-78956,238,-37781);var bad=new BlockPos(-79038,239,-37829);var upper=bad.above();
        var original=new GhastDeferredWork();original.completed(240);original.retryHeight(at.y);
        original.defer(lower,"stone","earlier retained gap",true);
        original.defer(bad,"stone","fixed-height route failed after false layer advance",true);
        original.defer(upper,"stone","blocked before reaching layer height",false);
        var legacy=original.snapshot();legacy.remove("version");
        var recovered=GhastDeferredWork.read(legacy);
        check(recovered.recoverFrontier(240,at.y)==239,"captured false Y240 frontier was retained");
        check(recovered.completedThrough()==238 && Double.isNaN(recovered.retryHeight()),"false processed floor or retry height survived migration");
        check(recovered.failed(lower) && !recovered.excluded(bad) && !recovered.excluded(upper),"migration erased real lower gaps or kept falsely archived whole layers");
        var reopened=GhastDeferredWork.read(recovered.snapshot());
        check(reopened.recoverFrontier(239,Double.NaN)==239 && reopened.failed(lower),"migrated frontier was not durable across another restart");
        var valid=GhastDeferredWork.read(legacy);
        check(valid.recoverFrontier(240,241.8)==240 && valid.failed(bad),"valid old one-shot failures were revived");
        var current=GhastDeferredWork.read(original.snapshot());
        check(current.recoverFrontier(240,at.y)==240 && current.failed(bad),"legacy repair was applied to a new-format checkpoint");
        System.out.println("Passed highest-built layered handoff, fresh/negative/completed starts, actual-height wall approach and captured0.10.64 frontier recovery");
    }
}
