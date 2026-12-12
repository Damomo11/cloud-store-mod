package dev.cloudflight;

import java.util.*;
import static dev.cloudflight.BuildMaterialDependenciesTest.*;
import static dev.cloudflight.BuildMaterialVerificationTest.retryNow;
import static dev.cloudflight.BuildMaterialWorkTest.steps;
import dev.cloudflight.building.BuildProjects;

/** Replay the original palace queue with an offline cloud and no game commands. */
final class ContinuousCraftTest {
    static void run()throws Exception {
        String shelf="minecraft:chiseled_bookshelf",bars="minecraft:iron_bars",door="minecraft:dark_oak_door";
        String capacity="操作失败：无法在保留 1 个保险槽位时装入单次合成材料和产物。";
        for(String id:List.of(shelf,bars,door))recipes.put(id,recipe(id,"minecraft:other"));
        var batch=new LinkedHashMap<String,Long>();batch.put(shelf,1270L);batch.put(bars,1237L);batch.put(door,50L);
        var work=start(batch,batch.keySet(),"");dispatch(work);
        check(cloud.craftedItem.equals(shelf),"wrong first material");
        cloud.complete(capacity);work.tick();
        check(!work.done()&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"definite rejection retained the order or stopped the queue");
        cloud.active=true;work.tick();check(cloud.commands==1,"next material sent while server was busy");
        cloud.active=false;retryNow(work);work.tick();
        check(cloud.commands==2&&cloud.craftedItem.equals(bars),"failed recipe blocked another material");
        check(cloud.lastPlanBody.getAsJsonArray("items").get(2).getAsJsonObject().get("item").getAsString().equals(shelf),"skipped recipe kept first claim on shared stock");
        complete(work,Map.of(bars,1237L),Set.of(shelf,door));
        complete(work,Map.of(bars,1237L,door,50L),Set.of(shelf));
        check(work.done()&&work.status().contains("跳过 1 种")&&cloud.submitted.equals(List.of(shelf+"=1270",bars+"=1237",door+"=50")),"failed material repeated or final summary missing");
        work=start(batch,batch.keySet(),"");dispatch(work);
        complete(work,Map.of(shelf,1000L),batch.keySet());
        check(cloud.commands==2&&cloud.craftedItem.equals(bars),"confirmed short shipment blocked the next order or repeated the first");
        cloud.complete("原合成订单尚未完成安全恢复");work.tick();
        check(work.done()&&cloud.commands==2&&BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"uncertain recovery let the queue submit more work");
        work=start(batch,batch.keySet(),shelf);dispatch(work);cloud.complete(capacity);steps(work,5);
        check(work.done()&&cloud.commands==1,"single-item failure dispatched unrelated items");
        work=start(batch,batch.keySet(),"");dispatch(work);work.stop();cloud.complete(capacity);steps(work,5);
        check(work.done()&&cloud.commands==1,"stop request ignored after failure");
        work=start(batch,batch.keySet(),"");dispatch(work);cloud.complete("合成未提交：默认仓库已变化");steps(work,5);
        check(work.done()&&cloud.commands==1,"global failure skipped as an item rejection");

        var stone=Map.of(BLOCK,7106L,SLAB,1664L);
        recipes.put(BLOCK,recipe(BLOCK,"minecraft:diorite"));recipes.put(SLAB,recipe(SLAB,BLOCK));
        recipes.get(BLOCK).addProperty("displayName","磨制闪长岩");
        recipes.get(SLAB).addProperty("displayName","磨制闪长岩台阶");
        work=start(stone,stone.keySet(),"");dispatch(work);
        cloud.quote=quote(Map.of(SLAB,1664L),Set.of(BLOCK));steps(work,3);
        check(cloud.commands==2&&cloud.craftedItem.equals(BLOCK),"stock proof did not advance the queue before the late receipt");
        for(String text:List.of("合成完成：磨制闪长岩台阶 ×1664，所有分单均已回原云仓并记账。","合成完成：磨制闪长岩台阶 ×7106","合成失败：磨制闪长岩台阶 ×1664")){
            check(!HubCraftReply.matchesOrder(text,BLOCK,"磨制闪长岩",7106),"stale labeled reply accepted");
            cloud.complete(text);work.tick();
            var action=BuildProjects.store.action(BuildProjects.project.id());
            check(!work.done()&&action.get("pending").getAsBoolean()&&!action.has("receiptAt")&&cloud.commands==2,"old receipt applied to the next material");
        }
        cloud.complete("合成完成：磨制闪长岩 ×7106，所有分单均已回原云仓并记账。");cloud.quote=quote(stone,Set.of());
        retryNow(work);steps(work,3);
        check(work.done()&&cloud.commands==2&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"current receipt did not reconcile");
        System.out.println("TRIER_QUEUE_OK old replies, tied quantities, short shipment, next orders, recovery, stop and single-item isolation");
    }
}
