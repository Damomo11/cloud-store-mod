package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.*;
import java.time.Instant;
import java.util.*;

/** One explicitly requested cloud-craft queue. Unknown outcomes are retained, never replayed. */
public final class BuildMaterialWork {
    private final BuildProjectData.Project project;
    private final String owner,scope,onlyItem;
    private final Map<String,Long> demand,baseline;
    private final boolean warehouseOnly;
    private boolean reserved;
    private final Set<String> completedItems=new HashSet<>();
    private final BuildCraftDependencies dependencies=new BuildCraftDependencies();
    private Map<String,Long> plannedInputs=Map.of(),missingBefore=Map.of();
    private boolean done,requested,stopRequested,manualAcknowledgement;
    private long nextPoll,deadline,receiptSequence,observedReceipt;
    private int readRetries;
    private String status="正在重新核对材料",stage="me",item="",lastVerifiedItem="";
    private JsonObject intent;
    private JsonElement serverTask=JsonNull.INSTANCE;
    public BuildMaterialWork(BuildProjectData.Project project,JsonObject check,String onlyItem){
        this.project=project;this.onlyItem=onlyItem;owner=HubCloudApi.text(check,"owner","");scope=project.scope();
        warehouseOnly=HubCloudApi.flag(check,"warehouseOnly");
        demand=BuildMaterialPlan.counts(check.getAsJsonObject("materials"));baseline=warehouseOnly?Map.of():Map.copyOf(GhastSupply.ids(GhastInventory.counts(false)));
        deadline=System.currentTimeMillis()+300000;
    }
    public String projectId(){return project.id();}
    public static BuildMaterialWork verifyPending(BuildProjectData.Project project,JsonObject check) {
        return verifyPending(project,check,false);
    }
    public static BuildMaterialWork verifyPending(BuildProjectData.Project project,JsonObject check,boolean manual) {
        var cloud=FlightClient.instance().warehouse();
        if(!cloud.loggedIn())throw new IllegalStateException("请先登录云仓，再核对原合成任务");
        if(!project.scope().equals(BuildProjects.scope())||!project.scope().equals(HubCloudApi.text(check,"scope",""))||
            !cloud.owner().equals(HubCloudApi.text(check,"owner",""))||!cloud.owner().equals(cloud.defaultOwner())||
            !project.sourceSha256().equals(HubCloudApi.text(check,"sourceSha256","")))
            throw new IllegalStateException("请切回原建筑和原默认仓库核对");
        var intent=BuildProjects.data().action(project.id());String item=HubCloudApi.text(intent,"itemId","");
        var work=new BuildMaterialWork(project,check,item);
        if(!intent.has("pending")||!intent.get("pending").getAsBoolean()||!work.owner.equals(HubCloudApi.text(intent,"owner",""))||
            !project.sourceSha256().equals(HubCloudApi.text(intent,"sourceSha256",""))||!work.demand.containsKey(item))
            throw new IllegalStateException("原合成记录与当前建筑或仓库不一致");
        work.intent=intent;
        work.item=item;
        work.stopRequested=true;
        work.manualAcknowledgement=manual;
        work.observedReceipt=FlightClient.instance().warehouse().craftReceiptSequence();
        work.status="正在查询本人任务并核对原合成库存";return work;
    }
    public boolean done(){return done;}
    public boolean ownsRobot(){return reserved&&!done;}
    public String status(){return status;}
    public void stop(){stopRequested=true;if(intent==null)end("合成队列已停止");else status="正在核对当前合成；核对后停止，不再提交下一项";}
    public void tick(){
        if(done)return;
        try{
            var cloud=FlightClient.instance().warehouse();long now=System.currentTimeMillis();
            if(!scope.equals(BuildProjects.scope())||!cloud.loggedIn()||!owner.equals(cloud.owner())||!owner.equals(cloud.defaultOwner()))throw new IllegalStateException("连接或默认仓库已变化");
            if(!reserved){
                if(GhastBuilder.active()&&GhastBuilder.pendingOrder()){status="等待施工当前取货单核对完成，再准备本建筑材料";deadline=now+300000;return;}
                reserved=true;
            }
            var notice=cloud.lastCraftNotice();
            if(intent!=null&&notice.sequence()>observedReceipt&&notice.item().equals(item)&&notice.owner().equals(owner)){
                observedReceipt=notice.sequence();BuildProjects.log(project,"material_craft_receipt",notice.message(),Map.of("itemId",item,"intent",intent));
                if(notice.kind().error()){
                    if(!BuildMaterialReply.record(project,notice))throw new IllegalStateException("合成原单记录发生变化，请核对");
                    intent=BuildProjects.data().action(project.id()).get("pending").getAsBoolean()?BuildProjects.data().action(project.id()):null;
                    end("机器人合成异常 · "+notice.message()+" · "+HubCraftReply.advice(notice.kind()));return;
                }
                if(notice.kind()==HubCraftReply.Kind.SUCCESS){
                    if(!BuildMaterialReply.record(project,notice))throw new IllegalStateException("合成原单记录发生变化，请核对");
                    intent=BuildProjects.data().action(project.id());stage="me";deadline=now+300000;status="已收到合成完成回执，正在核对云仓库存";
                }
            }
            if(now>deadline)throw new IllegalStateException("五分钟内未能确认任务结果");
            if(intent==null&&!sameInventory())throw new IllegalStateException("随身建材发生变化，请重新查询后再合成");
            if(requested||cloud.busy()||now<nextPoll)return;
            if(stage.equals("receipt")){
                stage="me";
            }
            if(stage.equals("me")){
                requested=true;
                cloud.buildingRequest("/api/me",null,result->{
                    requested=false;if(done)return;readRetries=0;
                    try{serverTask=result.has("active")?result.get("active").deepCopy():JsonNull.INSTANCE;
                        if(!serverTask.isJsonNull()){status="云仓正在处理本人任务，等待合成或恢复回仓";deadline=System.currentTimeMillis()+300000;stage="receipt";nextPoll=System.currentTimeMillis()+3000;return;}
                        stage=intent==null?"quote":"verify";
                    }catch(Exception e){fail(e);}
                },reason->{requested=false;readFailed(reason);});return;
            }
            if(stage.equals("quote")||stage.equals("verify")){
                var body=request(demand,baseline,cloud);if(body.getAsJsonArray("items").isEmpty()){end("随身材料已覆盖需求，无需合成");return;}
                boolean stockOnly=stage.equals("verify");String route=stockOnly?"/api/inventory/query":"/api/action/withdraw/plan";long began=System.nanoTime();
                BuildProjects.log(project,"material_query_started",stockOnly?"只读核对已合成材料库存":"规划后续材料合成",Map.of("stage",stage,"route",route,"items",body.getAsJsonArray("items").size(),"retry",readRetries));requested=true;
                cloud.buildingRequest(route,body,result->{requested=false;if(done)return;readRetries=0;try{
                    BuildProjects.log(project,"material_query_completed",stockOnly?"已收到材料库存核对结果":"已收到材料合成计划",Map.of("stockOnly",stockOnly,"elapsedMs",(System.nanoTime()-began)/1_000_000));quoted(result,cloud,stockOnly);
                }catch(Exception e){fail(e);}},reason->{requested=false;readFailed(reason);});
            }
        }catch(Exception e){fail(e);}
    }
    private void readFailed(String reason){
        if(done)return;
        boolean temporary=reason.startsWith("云仓连接失败：")||reason.contains("请求超时")||reason.contains("request timed out");
        if(temporary&&readRetries<3){
            long delay=5000L<<readRetries;readRetries++;nextPoll=System.currentTimeMillis()+delay;
            status="云仓查询暂时失败，"+(delay/1000)+" 秒后继续核对（"+readRetries+"/3）";
            BuildProjects.log(project,"material_query_retry",reason,Map.of("stage",stage,"retry",readRetries,"delayMs",delay,"pending",intent!=null));return;
        }
        fail(new IllegalStateException(reason));
    }
    private void quoted(JsonObject quote,HubWarehouse cloud,boolean stockOnly)throws Exception {
        if(!scope.equals(BuildProjects.scope())||!owner.equals(cloud.owner())||!owner.equals(cloud.defaultOwner()))throw new IllegalStateException("查询期间连接或默认仓库变化");
        if(!GhastQuote.current(HubCloudApi.array(quote,"requests"),demand,baseline))throw new IllegalStateException("材料预览与工程需求不一致");
        var rows=BuildMaterialPlan.parse(demand,baseline,quote);
        dependencies.observe(quote,demand.keySet());
        // A fresh read remains visible even when this queue must stop after verification.
        var saved=BuildProjects.data().check(project.id());saved.add("warehouseQuote",quote.deepCopy());saved.add("inventoryBaseline",new Gson().toJsonTree(baseline));saved.add("serverTask",serverTask);saved.addProperty("materialsFresh",true);saved.remove("refreshError");saved.addProperty("materialsQueriedAt",Instant.now().toString());BuildProjects.materialQuote(project,saved);
        if(intent!=null){
            var target=rows.stream().filter(r->r.itemId().equals(item)).findFirst().orElseThrow();
            boolean receipt=HubCloudApi.text(intent,"outcome","").equals("completion_unverified");
            if(target.missing()>0&&!receipt&&!manualAcknowledgement){stage="receipt";nextPoll=System.currentTimeMillis()+3000;status="原单成品尚未到账，继续核对云仓状态";return;}
            resolve(target.missing()==0?"covered":receipt?"completed_with_shortage":"manually_acknowledged",receipt?HubCloudApi.text(intent,"message",""):target.missing()==0?"云仓需求已覆盖，未推断实际合成数量":"玩家发起核对，已重新查询确认本人无运行或恢复任务；未自动补单");
            completedItems.add(item);
            if(target.missing()>0){end("原任务已核对结束，库存仍不足，请重新查询；未重复提交");return;}
            lastVerifiedItem=item;
            for(var row:rows)if(row.missing()>0&&completedItems.contains(row.itemId())){
                long increase=row.missing()-missingBefore.getOrDefault(row.itemId(),0L),budget=plannedInputs.getOrDefault(row.itemId(),0L);
                if(increase>0&&increase<=budget){
                    completedItems.remove(row.itemId());BuildProjects.log(project,"material_recipe_consumed","后续配方正常消耗建材，重新计入缺口",Map.of("consumer",item,"itemId",row.itemId(),"missingIncrease",increase,"plannedInputLimit",budget));
                }
            }
            if(stopRequested||!onlyItem.isEmpty()||!sameInventory()){end("当前任务已核对，队列停止");return;}
        }
        for(var row:rows)if(row.missing()>0&&completedItems.contains(row.itemId())){
            long limit=plannedInputs.getOrDefault(row.itemId(),0L);String reason="建材缺口超出配方范围 · "+row.name()+" 缺 "+row.missing()+"（本次配方消耗上限 "+limit+"）；请刷新材料核对，未循环合成";
            BuildProjects.log(project,"material_queue_failed",reason,Map.of("failureCode","unexplained_material_loss","consumer",item,"itemId",row.itemId(),"missing",row.missing(),"plannedInputLimit",limit));end(reason);return;
        }
        if(stopRequested){end("合成队列已停止");return;}
        if(stockOnly){
            if(rows.stream().anyMatch(r->r.missing()>0)){stage="quote";status="本单已核对完成，正在规划后续材料";return;}
            end("材料需求已覆盖");return;
        }
        var next=dependencies.next(rows,owner,onlyItem);
        if(next==null){end(rows.stream().anyMatch(r->r.missing()>0)?"能合成的项目已处理；仍有材料需补货，请查看缺口或发送 QQ 提醒":"材料需求已覆盖");return;}
        if(!sameInventory())throw new IllegalStateException("查询期间随身建材发生变化，请重新查询");
        item=next.itemId();long amount=Math.min(next.missing(),1_000_000);
        plannedInputs=BuildCraftDependencies.inputs(quote,item);var deficits=new HashMap<String,Long>();for(var row:rows)deficits.put(row.itemId(),row.missing());missingBefore=Map.copyOf(deficits);
        var nextIntent=BuildMaterialReply.intent(project,owner,item,amount,"material-page");
        nextIntent.add("preview",new Gson().toJsonTree(next));
        nextIntent.add("plannedInputs",new Gson().toJsonTree(plannedInputs));nextIntent.add("shortagesBefore",new Gson().toJsonTree(missingBefore));
        BuildProjects.data().action(project.id(),nextIntent);intent=nextIntent; // Durable before command dispatch, including a crash inside craft().
        BuildProjects.log(project,"material_craft_intent","提交云仓合成",Map.of("intent",intent.deepCopy()));
        observedReceipt=receiptSequence=cloud.craftReceiptSequence();cloud.craft(item,amount);deadline=System.currentTimeMillis()+300000;stage="receipt";status="等待合成并核对库存 · "+item+" ×"+amount;
    }
    private void resolve(String outcome,String message)throws Exception {
        var completed=intent.deepCopy();completed.addProperty("pending",false);completed.addProperty("outcome",outcome);completed.addProperty("resolvedAt",Instant.now().toString());completed.addProperty("message",message);
        BuildProjects.data().action(project.id(),completed);BuildProjects.log(project,"material_craft_resolved",message,Map.of("action",completed));intent=null;
        FlightClient.instance().warehouse().reconcileCraftWait(item,owner);
    }
    private void fail(Exception e){
        boolean received=intent!=null&&HubCloudApi.text(intent,"outcome","").equals("completion_unverified");
        BuildProjects.log(project,"material_queue_failed",FlightClient.message(e),Map.of("pending",intent!=null,"stage",stage,"receiptReceived",received,"lastVerifiedItem",lastVerifiedItem));
        String phase=received?"已收到完成回执，库存核对未完成":intent==null&&!lastVerifiedItem.isEmpty()?"本单已核对完成，后续材料规划已暂停":"合成已停止";
        end(phase+" · "+FlightClient.message(e)+(intent==null?"":"；原任务结果待核对，没有重发"));
    }
    private boolean sameInventory(){return warehouseOnly||sameMaterials(demand,baseline,GhastSupply.ids(GhastInventory.counts(false)));}
    private void end(String text){if(done)return;done=true;status=text;if(!GhastBuilder.active())FlightClient.instance().warehouse().buildingStopped();BuildProjects.log(project,"material_queue_stopped",text,Map.of("pending",intent!=null));GhastBuilder.report(text);}
    public static boolean sameMaterials(Map<String,Long> demand,Map<String,Long> a,Map<String,Long> b){return demand.keySet().stream().allMatch(id->Objects.equals(a.getOrDefault(id,0L),b.getOrDefault(id,0L)));}
    public static JsonObject request(Map<String,Long> demand,Map<String,Long> carried,HubWarehouse cloud){
        var body=new JsonObject();body.addProperty("ownerUuid",cloud.owner());body.addProperty("targetUsername",cloud.selfName());var items=new JsonArray();
        demand.forEach((id,n)->{long needed=n-carried.getOrDefault(id,0L);if(needed>0){var row=new JsonObject();row.addProperty("item",id);row.addProperty("amount",needed);row.addProperty("looseOnly",true);items.add(row);}});body.add("items",items);return body;
    }
}
