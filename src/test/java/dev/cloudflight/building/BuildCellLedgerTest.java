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
        check(cells.queueShortage(first)==BuildCellLedger.Shortage.QUEUED && published==cells.current && published.isEmpty(),"printer retained unfunded target");
        check(cells.nextBatch.keySet().equals(Set.of(first,second)) && cells.materialShortages.contains(first) && cells.batchShortages.contains(first),"lost shortage");
        check(!cells.pendingEvidence.contains(first) && !cells.intentTick.containsKey(first) && cells.nativePlacement.contains(first)
            && !cells.adjustmentBefore.containsKey(first) && !cells.missed.contains(first) && !cells.localTried.contains(first) && !cells.missingSince.containsKey(first),"dirty execution after shortage");
        cells.beginNextBatch();check(cells.current.size()==2 && cells.nextBatch.isEmpty() && cells.batchShortages.isEmpty() && cells.nativePlacement.contains(first) && cells.placeAttempts.get(first)==1,"incomplete batch rollover");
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
        cells=new BuildCellLedger();cells.loadTargets(Map.of(64,Map.of(first,stone,second,stone)));cells.advanceLayer(64);
        var wrong=Blocks.COBBLESTONE.defaultBlockState();cells.recordIntent(first,13,null,true);
        check(!cells.observeProtocolReceipt(first,stone,air,false,2) && cells.observeProtocolReceipt(first,stone,wrong,false,2),"early air snapshot masked a later V3 wrong-block receipt");
        cells.recordIntent(second,14,null,true);
        check(!cells.observeProtocolReceipt(second,stone,wrong,true,2),"accepted equivalent state trained a rejection");
        check(cells.v3Confirmed==0,"a plain stone echo is not evidence of property decoding");
        cells.recordIntent(second,15,null,false);
        check(!cells.observeProtocolReceipt(second,stone,wrong,false,2),"non-V3 action trained a rejection");
        int sent=15;
        for(var state:List.of(stone,wrong,Blocks.DIRT.defaultBlockState())){
            cells.restoreMissing(second,state);cells.reopenCell(second,state,true);
            for(int attempt=1;attempt<=BuildCellLedger.MAX_SILENT_V3;attempt++){
                sent+=BuildCellLedger.RECEIPT_WINDOW;cells.recordIntent(second,sent,null,true);
                cells.receive(second,state,air,false);
                check(!cells.learnSilentProtocol(second,state,air,sent+1) && cells.awaitingProtocol(second,sent+1),"early air trained twice or skipped receipt grace");
                check(cells.learnSilentProtocol(second,state,air,sent+BuildCellLedger.RECEIPT_WINDOW)==(attempt==BuildCellLedger.MAX_SILENT_V3),"wrong silent rejection threshold");
            }
            check(!cells.learnSilentProtocol(second,state,air,sent+BuildCellLedger.RECEIPT_WINDOW) && cells.nativePlacement.contains(second)
                && !cells.nativePlacementStates.contains(state),"silence did not stay local to the cell");
            check(!cells.shouldRejectAirProtocol(),"reopened states at one position counted as distinct silent cells");
            cells.confirmCell(second);
        }
        for(int cycle=0;cycle<BuildCellLedger.MAX_SHORTAGE_RETRIES;cycle++){
            check(cells.queueShortage(first)==BuildCellLedger.Shortage.QUEUED,"shortage budget spent too early");
            check(cells.queueShortage(first)==BuildCellLedger.Shortage.ABSENT,"queued twice");
            cells.beginNextBatch();cells.fund(List.of(first),0,1);
        }
        check(cells.queueShortage(first)==BuildCellLedger.Shortage.EXHAUSTED && cells.current.containsKey(first) && cells.nextBatch.isEmpty(),"exhausted cell re-funded or lost before deferral");
        cells.retire(first);cells.reopenCell(first,stone,true);
        check(cells.queueShortage(first)==BuildCellLedger.Shortage.QUEUED,"retired cell retained shortage history");
        var log=Blocks.OAK_LOG.defaultBlockState();var logPos=second.east();cells.current.put(logPos,log);
        cells.recordIntent(logPos,200,null,false);cells.observeProtocolReceipt(logPos,log,log,true,1);
        check(cells.v3Confirmed==0,"native oriented placement proved V3");
        cells.recordIntent(logPos,201,null,true);cells.observeProtocolReceipt(logPos,log,log,true,1);
        cells.observeProtocolReceipt(logPos,log,log,true,1);
        check(cells.v3Confirmed==1,"oriented V3 echo missing or counted twice");
        cells.current.put(second,stone);
        for(int index=0;index<3;index++){
            var pos=first.north(index+1);cells.current.put(pos,stone);
            for(int attempt=0;attempt<3;attempt++)cells.recordIntent(pos,210+12*attempt,null,true);
            check(cells.learnSilentProtocol(pos,stone,air,246) && cells.nativePlacement.contains(pos),"silent cell not learned");
            cells.recordIntent(second,247,null,true);cells.observeProtocolReceipt(second,stone,stone,true,1);
            check(cells.shouldRejectAirProtocol()==(index==2),"global degradation needs three distinct silent positions since proof");
            check(!cells.nativePlacementStates.contains(stone),"silence counted as wrong-state echo evidence");
        }
        System.out.println("Passed atomic ledger transitions, printer identity, late evidence, rollback and layer boundaries");
    }
}
