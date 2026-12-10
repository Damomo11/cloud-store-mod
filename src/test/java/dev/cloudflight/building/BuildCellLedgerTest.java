package dev.cloudflight.building;

import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;

public final class BuildCellLedgerTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}

    public static void main(String[] args){
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var cells=new BuildCellLedger();var first=new BlockPos(1,64,1);var second=first.east();var above=first.above();
        var stone=Blocks.STONE.defaultBlockState();var air=Blocks.AIR.defaultBlockState();
        var source=new LinkedHashMap<>(Map.of(first,stone,second,stone));
        cells.loadTargets(Map.of(64,source,65,Map.of(above,stone)));source.clear();cells.advanceLayer(64);
        check(cells.current.size()==2,"ledger must own its rows");
        var published=cells.fund(List.of(first,second),0,1);
        cells.echoed.put(first,stone);cells.missed.add(first);cells.localTried.add(first);cells.missingSince.put(first,1);
        cells.recordIntent(first,1,air,true);check(!cells.echoed.containsKey(first),"old echo survived a new intent");
        cells.rememberNative(first,stone,2);cells.rememberNative(first,stone,2);
        check(!cells.nativePlacementStates.contains(stone),"one cell cannot train a whole state");cells.rememberNative(second,stone,2);
        check(cells.queueShortage(first) && published==cells.current && published.isEmpty(),"printer retained unfunded target");
        check(cells.nextBatch.keySet().equals(Set.of(first,second)) && cells.materialShortages.contains(first) && cells.batchShortages.contains(first),"lost shortage");
        check(!cells.pendingEvidence.contains(first) && !cells.intentTick.containsKey(first) && !cells.nativePlacement.contains(first)
            && !cells.adjustmentBefore.containsKey(first) && !cells.missed.contains(first) && !cells.localTried.contains(first) && !cells.missingSince.containsKey(first),"dirty execution after shortage");
        cells.beginNextBatch();check(cells.current.size()==2 && cells.nextBatch.isEmpty() && cells.batchShortages.isEmpty(),"incomplete batch rollover");
        cells.recordIntent(first,9,null,true);cells.markReplacement(first);cells.deferCell(first,stone,"awaiting late receipt",false);
        check(!cells.current.containsKey(first) && cells.deferred.excluded(first) && cells.pendingEvidence.contains(first),"lost late-evidence fence");
        check(cells.receive(first,stone,stone,true).expected() && cells.confirmCell(first) && !cells.confirmCell(first),"late echo not settled exactly once");
        check(!cells.deferred.excluded(first) && !cells.replacements.contains(first) && !cells.deferredPlacement.contains(first) && !cells.placeAttempts.containsKey(first),"dirty confirmed cell");
        check(cells.reversal(first,air,10)==1 && cells.restoreMissing(first,stone),"rollback lost");cells.reopenCell(first,stone,false);
        check(cells.nextBatch.containsKey(first) && !cells.current.containsKey(first),"unfunded rollback visible");cells.reopenCell(first,stone,true);
        check(cells.missed.contains(first) && cells.current.containsKey(first) && !cells.nextBatch.containsKey(first),"funded rollback not visible");
        cells.recordIntent(first,12,null,true);cells.deferUnchanged(first,stone,"same failed state",true);
        check(cells.deferred.failed(first) && !cells.pendingEvidence.contains(first) && cells.targets.get(64).containsKey(first),"terminal deferral lost or liable to retry");
        cells.advanceLayer(65);check(cells.current.keySet().equals(Set.of(above)) && cells.deferred.failed(first) && cells.nativePlacementStates.contains(stone),"cross-layer work or evidence lost");
        check(cells.reversal(first,air,20)==2 && cells.reversal(first,air,1221)==1,"rollback window must survive confirmation but expire");
        System.out.println("Passed atomic ledger transitions, printer identity, late evidence, rollback and layer boundaries");
    }
}
