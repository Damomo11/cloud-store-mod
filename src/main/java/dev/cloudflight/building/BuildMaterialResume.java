package dev.cloudflight.building;

import com.google.gson.JsonObject;
import dev.cloudflight.building.BuildZoneGrid.ZoneId;
import dev.cloudflight.building.GhastProjectionPlan.ZonePass;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** Reconcile a paused build with a material edit, using the same source pass as the new bill. */
final class BuildMaterialResume {
    final BuildZoneCheckpoint saved;
    final GhastDeferredWork ledger;
    final BuildMaterialRules previous;
    private final BuildZoneIndex.Counts original=new BuildZoneIndex.Counts();
    private int firstChanged=Integer.MAX_VALUE;
    private final Set<ZoneId> reopen=new HashSet<>();

    BuildMaterialResume(BuildProjectData.Project project,JsonObject state,BuildZoneCheckpoint saved,GhastDeferredWork ledger){
        if(!project.id().equals(dev.cloudflight.HubCloudApi.text(state,"projectId",""))
                || !project.fingerprint().equals(dev.cloudflight.HubCloudApi.text(state,"projection","")))
            throw BuildZoneCheckpoint.invalid("材料调整前的工程或投影绑定不一致");
        if(project.unresolvedOrder() || dev.cloudflight.HubCloudApi.flag(state,"unresolvedOrder"))
            throw BuildZoneCheckpoint.invalid("材料调整前有未结清取货单");
        this.saved=saved;this.ledger=ledger;
        previous=new BuildMaterialRules(state.has("materialRules")?state.getAsJsonObject("materialRules"):new JsonObject());
    }

    void begin(GhastProjectionPlan plan){
        saved.checkBounds(plan);
        if(plan.scopeStart()!=saved.start(plan))throw BuildZoneCheckpoint.invalid("材料调整前后起始层不同");
        original.zonesByLayer.clear();firstChanged=Integer.MAX_VALUE;reopen.clear();
        plan.materialEdit=this;
    }
    void observe(BlockPos pos,ZoneId zone,BlockState source,BlockState target){
        var old=previous.apply(source);
        int y=pos.getY();
        if(!old.isAir())original.add(y,zone);
        // An omission cannot invalidate another completed cell. New/replaced targets must be revisited.
        if(target.isAir() || target==old || y>saved.layer() || y>firstChanged
                || saved.startLayer()!=null && y<saved.startLayer())return;
        if(y<firstChanged){firstChanged=y;reopen.clear();}
        reopen.add(zone);
    }

    record Result(BuildZoneCheckpoint checkpoint,GhastDeferredWork deferred) {}
    Result finish(GhastProjectionPlan plan){
        if(!plan.done() || plan.materialEdit!=this)throw BuildZoneCheckpoint.invalid("材料调整尚未完成核算");
        int start=saved.start(plan);
        saved.validate(plan,ledger,original.targetsFrom(start),original);
        int layer=Math.min(firstChanged,saved.layer());
        var indexed=plan.zonesAt(layer);
        var completed=new HashSet<>(layer<saved.layer()?original.zonesAt(layer):saved.completed());
        completed.retainAll(indexed);completed.removeAll(reopen);
        var order=new LinkedHashSet<ZoneId>();
        if(layer==saved.layer() && saved.pass()==ZonePass.WORK)order.addAll(saved.order());
        order.retainAll(indexed);
        if(!order.containsAll(indexed))
            order.addAll(BuildZoneGrid.orderForLayer(saved.active()==null?new ZoneId(0,0):saved.active(),indexed));
        var active=layer==saved.layer() && saved.pass()==ZonePass.WORK && order.contains(saved.active())?saved.active():null;
        // Resume unfinished seams as full zone checks. A previous retry is rescheduled from the filtered ledger.
        var next=ledger.forMaterials(layer,start,pos->unchanged(plan,pos));
        long total=plan.targetsFrom(start);
        long verified=total-plan.targetsFrom(layer);
        for(var zone:completed)verified+=plan.zoneTargets(layer,zone);
        for(var e:next.entries())if(e.pos().getY()<layer || completed.contains(ZoneId.of(e.pos())))verified--;
        var checkpoint=new BuildZoneCheckpoint(layer,ZonePass.WORK,active,completed,Set.of(),List.copyOf(order),Set.of(),
            verified,plan.unverifiedFrom(layer,completed),saved.startLayer(),false);
        checkpoint.validate(plan,next,total);
        return new Result(checkpoint,next);
    }
    boolean unchanged(GhastProjectionPlan plan,BlockPos pos){
        var raw=plan.sourceState(pos);
        var old=previous.apply(raw);
        return !old.isAir() && old==plan.rules.apply(raw);
    }
}
