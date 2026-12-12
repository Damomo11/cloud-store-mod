package dev.cloudflight;
import com.google.gson.*;import dev.cloudflight.building.*;import java.nio.file.*;import java.util.*;
public final class BuildMaterialWorkTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static JsonObject json(String text){return JsonParser.parseString(text).getAsJsonObject();}
    static JsonObject quote(int missing){return json("{\"requests\":[{\"itemId\":\"minecraft:stone\",\"amount\":8}],\"allocated\":[{\"itemId\":\"minecraft:stone\",\"amount\":"+(8-missing)+"}],\"shortages\":[{\"itemId\":\"minecraft:stone\",\"missing\":"+missing+"}],\"craft\":[{\"itemId\":\"minecraft:stone\",\"status\":\"planned\",\"amount\":"+missing+",\"ownerUuid\":\"owner-a\",\"plan\":{\"inventoryUses\":[]}}]}");}
    static Path file;
    static BuildMaterialWork start()throws Exception {
        file=Files.createTempDirectory("material-work").resolve("projects.json");BuildProjects.store=new BuildProjectData(file);BuildProjects.project=BuildProjects.store.create("Fixture","a".repeat(24)+"/11111111-1111-4111-8111-111111111111","minecraft:overworld","fixture",json("{}"),"a".repeat(64),"");
        var cloud=FlightClient.instance().cloud;cloud.logged=true;cloud.active=false;cloud.craftTask=null;cloud.failQuote=false;cloud.changeDuringQuote=false;cloud.busyFlag=false;cloud.commands=0;cloud.submitted.clear();cloud.pending="";cloud.reply="";cloud.quote=quote(8);GhastInventory.have=Map.of();
        cloud.meFailures=cloud.planFailures=cloud.stockFailures=0;cloud.readRoutes.clear();cloud.readError="云仓连接失败：request timed out";
        GhastBuilder.active=GhastBuilder.pending=false;
        return new BuildMaterialWork(BuildProjects.project,json("{\"owner\":\"owner-a\",\"materials\":{\"minecraft:stone\":8},\"inventoryBaseline\":{}}"),"");
    }
    static void steps(BuildMaterialWork work,int n){for(int i=0;i<n;i++)work.tick();}
    static JsonObject savedCheck(){var check=json("{\"owner\":\"owner-a\",\"materials\":{\"minecraft:stone\":8},\"materialsFresh\":false,\"materialsQueriedAt\":\"2020-01-01T00:00:00Z\"}");check.addProperty("scope",BuildProjects.project.scope());check.addProperty("sourceSha256",BuildProjects.project.sourceSha256());return check;}
    public static void main(String[] args)throws Exception {
        var cloud=FlightClient.instance().cloud;
        var normal=start();steps(normal,2);check(cloud.commands==1&&BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"intent and one command must be present before completion");
        cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);steps(normal,4);check(normal.done()&&cloud.commands==1&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"verified result must close exactly one intent");
        var disconnect=start();steps(disconnect,2);cloud.logged=false;disconnect.tick();check(disconnect.done()&&cloud.commands==1,"disconnect must stop further commands");check(new BuildProjectData(file).action(BuildProjects.project.id()).get("pending").getAsBoolean(),"unknown result must survive restart");steps(disconnect,10);check(cloud.commands==1,"a stopped queue must never replay");
        var shortage=start();steps(shortage,2);cloud.complete("合成完成：石头 ×8");cloud.quote=quote(4);steps(shortage,5);check(shortage.done()&&cloud.commands==1&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"confirmed completion with later shortage must stop without blind retry");
        var failure=start();steps(failure,2);cloud.complete("仓库内原料不足，无法合成");steps(failure,4);check(failure.done()&&cloud.commands==1&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"definite rejection must resolve intent and stop");
        var http=start();cloud.failQuote=true;steps(http,4);check(http.done()&&cloud.commands==0&&BuildProjects.store.action(BuildProjects.project.id()).isEmpty(),"failed preview must not dispatch");
        var retryMe=start();steps(retryMe,2);cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);cloud.meFailures=1;
        var end=BuildMaterialWork.class.getDeclaredField("deadline");end.setAccessible(true);end.setLong(retryMe,System.currentTimeMillis()+1000);
        retryMe.tick();check(!retryMe.done()&&BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"a transient post-craft status read stopped the queue or discarded its original intent");
        check(end.getLong(retryMe)>System.currentTimeMillis()+290000,"successful craft receipt did not leave a separate bounded stock-verification window");
        var poll=BuildMaterialWork.class.getDeclaredField("nextPoll");poll.setAccessible(true);check(poll.getLong(retryMe)>System.currentTimeMillis(),"transient read retry has no backoff");
        cloud.meFailures=1;retryMe.tick();check(cloud.meFailures==1,"backoff allowed an immediate repeated HTTP call");cloud.meFailures=0;poll.setLong(retryMe,0);steps(retryMe,3);
        check(retryMe.done()&&cloud.commands==1&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"retried status read failed to close exactly one original craft");
        var retryPlan=start();steps(retryPlan,2);cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);cloud.stockFailures=1;steps(retryPlan,2);
        check(!retryPlan.done()&&cloud.commands==1,"transient stock verification replayed the mutation or stopped immediately");poll.setLong(retryPlan,0);retryPlan.tick();check(retryPlan.done()&&cloud.commands==1,"stock read retry did not reconcile the existing command");
        var exhausted=start();steps(exhausted,2);cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);cloud.meFailures=4;
        for(int i=0;i<4;i++){poll.setLong(exhausted,0);exhausted.tick();}
        check(exhausted.done()&&cloud.commands==1&&BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"exhausted read retries lost the original order or repeated crafting");
        var forbidden=start();steps(forbidden,2);cloud.complete("合成完成：石头 ×8");cloud.meFailures=1;cloud.readError="HTTP 403 forbidden";forbidden.tick();check(forbidden.done()&&cloud.commands==1,"permission failure was retried as a network interruption");
        var boundedReceipt=start();steps(boundedReceipt,2);cloud.active=true;cloud.complete("合成完成：石头 ×8");boundedReceipt.tick();end.setLong(boundedReceipt,0);boundedReceipt.tick();check(boundedReceipt.done()&&cloud.commands==1,"the same success receipt renewed verification indefinitely");
        start();GhastInventory.have=Map.of("minecraft:stone",1L);cloud.quote=quote(7);cloud.quote.getAsJsonArray("requests").get(0).getAsJsonObject().addProperty("amount",7);cloud.quote.getAsJsonArray("allocated").get(0).getAsJsonObject().addProperty("amount",0);
        var updatedBeforeStart=new BuildMaterialWork(BuildProjects.project,json("{\"owner\":\"owner-a\",\"materials\":{\"minecraft:stone\":8},\"inventoryBaseline\":{}}"),"");steps(updatedBeforeStart,2);check(cloud.commands==1&&cloud.craftedAmount==7,"current inventory before queue creation was rejected or overcrafted");
        var lateInventory=start();cloud.changeDuringQuote=true;steps(lateInventory,4);check(lateInventory.done()&&cloud.commands==0,"late inventory changes must invalidate the command quantity");
        var stop=start();steps(stop,2);stop.stop();check(!stop.done(),"stopping must still reconcile a dispatched task");cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);steps(stop,4);check(stop.done()&&cloud.commands==1,"stop must finish current verification without next dispatch");
        var saveFailure=start();Files.delete(file);Files.createDirectory(file);Files.writeString(file.resolve("keep"),"keep");steps(saveFailure,4);check(saveFailure.done()&&cloud.commands==0,"failed intent persistence must prevent command dispatch");
        String error="barrel@-23047,-51,-24782 失败，实际放入 0 个潜影盒。；自动恢复未完成（留待重连或人工执行 !合成恢复）：自动恢复超时（120 秒）";
        var blockedHttp=start();steps(blockedHttp,2);cloud.busyFlag=true;cloud.complete(error);blockedHttp.tick();check(blockedHttp.done()&&blockedHttp.status().contains("120 秒"),"a busy HTTP request must not hide a craft failure");check(BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"recovery-required failure must retain original intent");
        var late=start();steps(late,2);var deadline=BuildMaterialWork.class.getDeclaredField("deadline");deadline.setAccessible(true);deadline.setLong(late,0);late.tick();check(late.done(),"timeout fixture did not stop queue");String request=BuildProjects.store.action(BuildProjects.project.id()).get("requestId").getAsString();cloud.complete(error);
        check(BuildMaterialReply.record(BuildProjects.project,cloud.lastCraftNotice()),"late reply after timeout was not persisted");var saved=new BuildProjectData(file).action(BuildProjects.project.id());check(saved.get("pending").getAsBoolean()&&saved.get("outcome").getAsString().equals("recovery_required")&&saved.get("message").getAsString().equals(error)&&saved.get("requestId").getAsString().equals(request),"late recovery report lost original identity or error across restart");
        check(!BuildMaterialReply.record(BuildProjects.project,cloud.lastCraftNotice()),"same recovery receipt recorded twice");
        var other=new HubCraftReply.Notice(cloud.receipt+1,java.time.Instant.now().toString(),"minecraft:diamond",cloud.owner(),HubCraftReply.Kind.FAILED,"操作失败：other");check(!BuildMaterialReply.record(BuildProjects.project,other),"another material's reply closed this intent");
        other=new HubCraftReply.Notice(cloud.receipt+1,java.time.Instant.now().toString(),cloud.craftedItem,"other-owner",HubCraftReply.Kind.FAILED,"操作失败：other");check(!BuildMaterialReply.record(BuildProjects.project,other),"another warehouse's reply closed this intent");
        steps(late,10);check(cloud.commands==1,"late recovery reply caused automatic resubmission");
        cloud.complete("合成完成：石头 ×8");check(BuildMaterialReply.record(BuildProjects.project,cloud.lastCraftNotice())&&BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"late success must still require stock verification");
        cloud.quote=quote(0);var verifyLate=BuildMaterialWork.verifyPending(BuildProjects.project,savedCheck());steps(verifyLate,3);
        check(verifyLate.done()&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean()&&cloud.commands==1&&cloud.craftPending().isEmpty(),"late completion did not close the original intent without another craft command");
        var longOrder=start();steps(longOrder,2);cloud.active=true;deadline.setLong(longOrder,System.currentTimeMillis()+1000);longOrder.tick();
        check(!longOrder.done()&&deadline.getLong(longOrder)>System.currentTimeMillis()+290000,"confirmed running task did not renew the bounded status-observation window");
        long bound=System.currentTimeMillis()+10000;deadline.setLong(longOrder,bound);poll.setLong(longOrder,0);longOrder.tick();
        check(deadline.getLong(longOrder)==bound,"unchanged task renewed the deadline");
        var group=cloud.craftTask=json("{\"type\":\"craft\",\"operationId\":\"g1\",\"itemId\":\"minecraft:stone\",\"ownerUuid\":\"owner-a\",\"confirmedBatches\":17,\"stored\":3}");
        poll.setLong(longOrder,0);longOrder.tick();
        check(deadline.getLong(longOrder)>bound&&longOrder.status().contains("3/8"),"group progress was not observed");
        deadline.setLong(longOrder,bound);
        group.addProperty("type","craft_recovery");group.addProperty("phase","recovery_required");
        poll.setLong(longOrder,0);longOrder.tick();
        group.addProperty("confirmedBatches",16);poll.setLong(longOrder,0);longOrder.tick();
        group.addProperty("confirmedBatches",17);poll.setLong(longOrder,0);longOrder.tick();
        check(deadline.getLong(longOrder)==bound,"phase changes or stale snapshots renewed a stuck group");
        for(String key:java.util.List.of("ownerUuid","itemId","operationId","username")){
            var unrelated=group.deepCopy();unrelated.addProperty(key,"foreign");unrelated.addProperty("confirmedBatches",19);cloud.craftTask=unrelated;
            poll.setLong(longOrder,0);longOrder.tick();
            check(deadline.getLong(longOrder)==bound,"unrelated task renewed our group by "+key);
        }
        cloud.craftTask=group;group.addProperty("confirmedBatches",18);poll.setLong(longOrder,0);longOrder.tick();
        check(deadline.getLong(longOrder)>bound,"confirmed recovery batch did not advance the original group");
        cloud.meFailures=1;cloud.readError="云仓返回了无法识别的响应（HTTP 502）";poll.setLong(longOrder,0);longOrder.tick();
        check(!longOrder.done()&&poll.getLong(longOrder)>System.currentTimeMillis(),"gateway failure discarded the original order");
        cloud.active=false;cloud.quote=quote(0);poll.setLong(longOrder,0);steps(longOrder,3);
        check(longOrder.done()&&cloud.commands==1&&cloud.craftPending().isEmpty(),"idle task with delivered stock required a chat receipt or replayed the order");
        manualReconciliation();
        backgroundPreparation();
        BuildMaterialVerificationTest.run();
        BuildMaterialDependenciesTest.run();
        ContinuousCraftTest.run();
        System.out.println("Passed actual material queue with offline transport: durable dispatch, success, disconnect, shortage, rejection, timeout, late inventory, stop and persistence failure; no network/game actions");
    }
    static void backgroundPreparation()throws Exception {
        var cloud=FlightClient.instance().cloud;
        var waiting=start();GhastBuilder.active=true;GhastBuilder.pending=true;steps(waiting,3);
        check(cloud.commands==0&&!waiting.ownsRobot()&&!waiting.done()&&cloud.readRoutes.isEmpty(),"background queue took a robot before the original construction delivery settled");
        GhastBuilder.pending=false;steps(waiting,2);check(cloud.commands==1&&waiting.ownsRobot(),"background queue could not acquire the idle robot");
        cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);steps(waiting,4);check(waiting.done()&&!waiting.ownsRobot()&&cloud.commands==1,"completed queue retained robot ownership or duplicated the craft");
        start();GhastBuilder.pending=true;GhastInventory.have=Map.of("minecraft:stone",64L);
        var independent=new BuildMaterialWork(BuildProjects.project,json("{\"owner\":\"owner-a\",\"materials\":{\"minecraft:stone\":8},\"warehouseOnly\":true}"),"");
        cloud.changeDuringQuote=true;steps(independent,2);check(cloud.commands==1&&cloud.craftedAmount==8,"another building consumed reserved backpack material or was blocked by its paused original order");
        GhastInventory.have=Map.of("minecraft:stone",32L);cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);steps(independent,4);
        check(independent.done()&&cloud.commands==1,"unrelated pickup interrupted another building's warehouse-only preparation");
        GhastBuilder.active=GhastBuilder.pending=false;
        System.out.println("BACKGROUND_MATERIALS_OK pending-order wait, robot handoff, independent warehouse-only demand, changing backpack and exact-once craft");
    }
    static void manualReconciliation()throws Exception {
        var cloud=FlightClient.instance().cloud;
        var original=start();steps(original,2);var stale=savedCheck();cloud.quote=quote(4);cloud.readRoutes.clear();
        var verify=BuildMaterialWork.verifyPending(BuildProjects.project,stale,true);steps(verify,2);
        check(verify.done()&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean()&&cloud.commands==1,"manual reconciliation required fresh geometry cache, lost shortage acknowledgement, or recrafted");
        check(cloud.readRoutes.equals(List.of("/api/me","/api/inventory/query")),"manual acknowledgement did not independently read current task and inventory");
        check(BuildProjects.store.action(BuildProjects.project.id()).get("outcome").getAsString().equals("manually_acknowledged"),"manual acknowledgement falsely reported stock coverage");
        original=start();steps(original,2);cloud.active=true;cloud.readRoutes.clear();verify=BuildMaterialWork.verifyPending(BuildProjects.project,savedCheck(),true);steps(verify,2);
        check(!verify.done()&&BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean()&&cloud.readRoutes.equals(List.of("/api/me")),"running or recovering server task was acknowledged as finished");
        original=start();steps(original,2);cloud.stockFailures=4;verify=BuildMaterialWork.verifyPending(BuildProjects.project,savedCheck(),true);steps(verify,2);
        for(int i=0;i<3;i++)BuildMaterialVerificationTest.retryNow(verify);
        check(verify.done()&&BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean()&&cloud.commands==1,"failed inventory query cleared or repeated the original order");
        original=start();steps(original,2);cloud.logged=false;
        try{BuildMaterialWork.verifyPending(BuildProjects.project,savedCheck(),true);throw new AssertionError("offline manual reconciliation accepted");}
        catch(IllegalStateException expected){check(expected.getMessage().contains("登录"),"login failure was misreported as stale materials");}
        cloud.logged=true;var wrong=savedCheck();wrong.addProperty("owner","other-owner");
        try{BuildMaterialWork.verifyPending(BuildProjects.project,wrong,true);throw new AssertionError("another warehouse acknowledged the original");}catch(IllegalStateException expected){}
        wrong=savedCheck();wrong.addProperty("sourceSha256","b".repeat(64));
        try{BuildMaterialWork.verifyPending(BuildProjects.project,wrong,true);throw new AssertionError("another blueprint acknowledged the original");}catch(IllegalStateException expected){}
        for(boolean removed:List.of(false,true)){
            original=start();steps(original,2);var snapshot=savedCheck();
            if(removed)snapshot.add("materials",json("{\"minecraft:dirt\":1}"));else GhastInventory.have=Map.of("minecraft:stone",8L);
            cloud.readRoutes.clear();verify=BuildMaterialWork.verifyPending(BuildProjects.project,snapshot,true);steps(verify,3);
            check(verify.done()&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean()
                &&cloud.commands==1&&cloud.readRoutes.equals(List.of("/api/me","/api/inventory/query")),"old line lost during reconciliation");
        }
        System.out.println("Passed fresh manual reconciliation: stale cache, idle shortage, active recovery, read failure, login and original warehouse/blueprint guards");
    }
}
