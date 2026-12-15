package dev.cloudflight.building;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** Client-thread owner of outstanding work. Only the funded projection is published to the printer. */
final class BuildCellLedger {
    final NavigableMap<Integer,Map<BlockPos,BlockState>> targets=new TreeMap<>();
    Map<BlockPos,BlockState> current=new LinkedHashMap<>();
    final Map<BlockPos,BlockState> nextBatch=new LinkedHashMap<>(),echoed=new HashMap<>();
    final Set<BlockPos> pendingEvidence=new HashSet<>(),deferredPlacement=new HashSet<>();
    final Map<BlockPos,Integer> intentTick=new HashMap<>(),placeAttempts=new HashMap<>(),missingSince=new HashMap<>();
    static final int MAX_SHORTAGE_RETRIES=3;
    private final Map<BlockPos,Integer> shortageRetries=new HashMap<>();
    static final int RECEIPT_WINDOW=12,MAX_SILENT_V3=3;
    private record ProtocolIntent(BlockState wanted,int tick,int attempts){}
    private final Map<BlockPos,ProtocolIntent> protocolIntents=new HashMap<>();
    long v3Confirmed;
    private final Set<BlockPos> consecutiveSilentV3Cells=new HashSet<>();
    final Map<BlockPos,BlockState> adjustmentBefore=new HashMap<>(),lastNativeFailure=new HashMap<>();
    final Set<BlockPos> nativePlacement=new HashSet<>(),missed=new LinkedHashSet<>(),localTried=new HashSet<>();
    final Set<BlockPos> replacements=new HashSet<>(),materialShortages=new HashSet<>(),batchShortages=new LinkedHashSet<>();
    final Map<BlockPos,GhastWorkMaterials.Requirement> workMaterials=new HashMap<>();
    final Set<BlockState> nativePlacementStates=new HashSet<>();
    private final Map<BlockState,Set<BlockPos>> nativeEvidence=new HashMap<>();
    private record Reversal(BlockState state,int tick,int count){}
    private final LinkedHashMap<BlockPos,Reversal> reversals=new LinkedHashMap<>();
    GhastDeferredWork deferred=new GhastDeferredWork();

    int recordIntent(BlockPos pos,int tick,BlockState adjustment,boolean protocol){
        var cell=pos.immutable();
        echoed.remove(cell);pendingEvidence.add(cell);intentTick.put(cell,tick);
        if(protocol){
            var previous=protocolIntents.get(cell);var wanted=current.get(cell);
            protocolIntents.put(cell,new ProtocolIntent(wanted,tick,previous!=null && previous.wanted()==wanted?previous.attempts()+1:1));
        }else protocolIntents.remove(cell);
        if(adjustment!=null)adjustmentBefore.put(cell,adjustment);else adjustmentBefore.remove(cell);
        return placeAttempts.merge(cell,1,Integer::sum);
    }
    boolean observeProtocolReceipt(BlockPos pos,BlockState wanted,BlockState actual,boolean matches,int threshold){
        if(actual.isAir())return false;
        var intent=protocolIntents.remove(pos);
        if(intent==null || intent.wanted()!=wanted)return false;
        if(matches){
            if(BuildProtocol.encode(pos,wanted).x!=pos.getX()){v3Confirmed++;consecutiveSilentV3Cells.clear();}
            return false;
        }
        return GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.REBUILD
            && rememberNative(pos,wanted,threshold);
    }
    boolean awaitingProtocol(BlockPos pos,int tick){
        var intent=protocolIntents.get(pos);return intent!=null && tick-intent.tick()<RECEIPT_WINDOW;
    }
    boolean learnSilentProtocol(BlockPos pos,BlockState wanted,BlockState actual,int tick){
        var intent=protocolIntents.get(pos);
        if(!actual.isAir() || intent==null || intent.wanted()!=wanted || intent.attempts()<MAX_SILENT_V3 || awaitingProtocol(pos,tick))return false;
        var cell=pos.immutable();
        protocolIntents.remove(cell);nativePlacement.add(cell);
        consecutiveSilentV3Cells.add(cell);return true;
    }
    boolean shouldRejectAirProtocol(){return consecutiveSilentV3Cells.size()>=3;}
    boolean rememberNative(BlockPos pos,BlockState wanted,int threshold){
        if(!nativePlacementStates.contains(wanted)){
            var samples=nativeEvidence.computeIfAbsent(wanted,key->new HashSet<>());
            samples.add(pos.immutable());
            if(samples.size()>=threshold){nativePlacementStates.add(wanted);nativeEvidence.remove(wanted);}
        }
        return nativePlacement.add(pos.immutable());
    }
    int reversal(BlockPos pos,BlockState state,int tick){
        expireReversals(tick);var previous=reversals.remove(pos);
        int count=previous!=null && previous.state()==state && tick-previous.tick()<=1200?previous.count()+1:1;
        reversals.put(pos.immutable(),new Reversal(state,tick,count));return count;
    }
    void expireReversals(int tick){
        while(!reversals.isEmpty() && tick-reversals.firstEntry().getValue().tick()>1200)reversals.pollFirstEntry();
    }
    record Receipt(boolean expected,boolean advanced,boolean repeatedFailure,boolean timed){}
    Receipt receive(BlockPos pos,BlockState wanted,BlockState actual,boolean matches){
        if(matches)materialShortages.remove(pos);
        if(!pendingEvidence.remove(pos) && !(matches && deferred.excluded(pos)))return new Receipt(false,false,false,false);
        boolean advanced=GhastBlockInteraction.advanced(wanted,adjustmentBefore.remove(pos),actual);
        if(advanced)placeAttempts.put(pos.immutable(),1);
        boolean repeated=!matches && nativePlacement.contains(pos) && actual.is(wanted.getBlock())
            && GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.REBUILD
            && actual==lastNativeFailure.put(pos.immutable(),actual);
        boolean timed=intentTick.remove(pos)!=null;
        if(!repeated){deferred.resolved(pos);deferredPlacement.remove(pos);}
        return new Receipt(true,advanced,repeated,timed);
    }
    boolean restoreMissing(BlockPos pos,BlockState wanted){
        return targets.computeIfAbsent(pos.getY(),height->new LinkedHashMap<>()).putIfAbsent(pos.immutable(),wanted)==null;
    }
    void markReplacement(BlockPos pos){
        replacements.add(pos.immutable());localTried.remove(pos);if(current.containsKey(pos))missed.add(pos.immutable());
    }
    private void clearExecution(BlockPos pos){
        intentTick.remove(pos);protocolIntents.remove(pos);adjustmentBefore.remove(pos);
        workMaterials.remove(pos);missed.remove(pos);localTried.remove(pos);missingSince.remove(pos);batchShortages.remove(pos);
    }
    private void forgetCell(BlockPos pos){
        clearExecution(pos);placeAttempts.remove(pos);lastNativeFailure.remove(pos);nativePlacement.remove(pos);shortageRetries.remove(pos);
    }
    boolean confirmCell(BlockPos pos){
        var row=targets.get(pos.getY());boolean outstanding=row!=null && row.remove(pos)!=null;
        current.remove(pos);nextBatch.remove(pos);forgetCell(pos);echoed.remove(pos);pendingEvidence.remove(pos);
        replacements.remove(pos);materialShortages.remove(pos);deferredPlacement.remove(pos);deferred.resolved(pos);
        return outstanding;
    }
    boolean deferCell(BlockPos pos,BlockState wanted,String reason,boolean retry){
        deferred.defer(pos,wanted.toString(),reason,retry);
        retire(pos);return deferredPlacement.add(pos.immutable());
    }
    boolean deferUnchanged(BlockPos pos,BlockState wanted,String reason,boolean retry){
        pendingEvidence.remove(pos);return deferCell(pos,wanted,reason,retry);
    }
    void retire(BlockPos pos){
        current.remove(pos);nextBatch.remove(pos);forgetCell(pos);replacements.remove(pos);materialShortages.remove(pos);
    }
    void unverified(BlockPos pos,String reason){
        deferred.unverified(pos,current.get(pos).toString(),reason);retire(pos);
    }
    enum Shortage { ABSENT, QUEUED, EXHAUSTED }
    Shortage queueShortage(BlockPos pos){
        var wanted=current.get(pos);if(wanted==null)return Shortage.ABSENT;
        pos=pos.immutable();if(shortageRetries.merge(pos,1,Integer::sum)>MAX_SHORTAGE_RETRIES)return Shortage.EXHAUSTED;
        current.remove(pos);clearExecution(pos);pendingEvidence.remove(pos);nextBatch.put(pos,wanted);
        materialShortages.add(pos);if(!replacements.contains(pos))batchShortages.add(pos);return Shortage.QUEUED;
    }
    void reopenCell(BlockPos pos,BlockState wanted,boolean funded){
        pos=pos.immutable();deferredPlacement.remove(pos);localTried.remove(pos);
        if(funded){nextBatch.remove(pos);batchShortages.remove(pos);materialShortages.remove(pos);current.put(pos,wanted);missed.add(pos);}
        else {current.remove(pos);clearExecution(pos);nextBatch.put(pos,wanted);}
    }
    void keepOnLayer(BlockPos pos,BlockState wanted){
        current.put(pos,wanted);nextBatch.remove(pos);deferredPlacement.remove(pos);deferred.keepOnLayer(pos,wanted.toString());
    }
    void resetBatch(){
        missed.clear();localTried.clear();missingSince.clear();batchShortages.clear();
    }
    void clearBatchExecution(){
        intentTick.clear();protocolIntents.clear();adjustmentBefore.clear();deferredPlacement.clear();workMaterials.clear();
    }
    private void clearLayerHistory(){
        placeAttempts.clear();lastNativeFailure.clear();nativePlacement.clear();shortageRetries.clear();
    }
    void loadTargets(Map<Integer,Map<BlockPos,BlockState>> rows){
        targets.clear();rows.forEach((height,row)->targets.put(height,new LinkedHashMap<>(row)));
        current=new LinkedHashMap<>();nextBatch.clear();resetBatch();clearBatchExecution();clearLayerHistory();
        replacements.removeIf(pos->!outstanding(pos));materialShortages.removeIf(pos->!outstanding(pos));
        echoed.keySet().removeIf(pos->!outstanding(pos));pendingEvidence.removeIf(pos->!outstanding(pos));
    }
    private boolean outstanding(BlockPos pos){return targets.getOrDefault(pos.getY(),Map.of()).containsKey(pos);}
    void advanceLayer(int height){
        clearBatchExecution();clearLayerHistory();resetBatch();nextBatch.clear();current=new LinkedHashMap<>();
        targets.getOrDefault(height,Map.of()).forEach((pos,state)->{if(!deferred.excluded(pos))current.put(pos,state);});
    }
    void beginRetry(Set<BlockPos> due){
        clearBatchExecution();resetBatch();nextBatch.clear();current=new LinkedHashMap<>();
        for(var pos:due){if(outstanding(pos))current.put(pos,targets.get(pos.getY()).get(pos));else deferred.resolved(pos);}
    }
    void beginNextBatch(){
        current=new LinkedHashMap<>(nextBatch);nextBatch.clear();clearBatchExecution();resetBatch();
    }
    void beginStrip(Map<BlockPos,BlockState> segment){
        current=new LinkedHashMap<>(segment);nextBatch.clear();echoed.clear();clearBatchExecution();resetBatch();
    }
    Map<BlockPos,BlockState> selectQueued(Collection<BlockPos> ready){
        var selected=new ConcurrentHashMap<BlockPos,BlockState>();
        for(var pos:ready)selected.put(pos,nextBatch.remove(pos));
        current.forEach((pos,state)->{nextBatch.put(pos,state);clearExecution(pos);});
        current=selected;resetBatch();return selected;
    }
    Map<BlockPos,BlockState> fund(List<BlockPos> ordered,int first,int end){
        var selected=new ConcurrentHashMap<BlockPos,BlockState>();
        for(int index=0;index<ordered.size();index++){
            var pos=ordered.get(index);
            if(index>=first && index<end)selected.put(pos,current.get(pos));
            else {nextBatch.put(pos,current.get(pos));clearExecution(pos);}
        }
        current=selected;return selected;
    }
}
