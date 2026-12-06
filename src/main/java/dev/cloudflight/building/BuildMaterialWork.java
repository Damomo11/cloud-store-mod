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
    private final Set<String> completedItems=new HashSet<>();
    private boolean done,requested,stopRequested;
    private long nextPoll,deadline,receiptSequence,observedReceipt;
    private String status="正在重新核对材料",stage="me",item="";
    private JsonObject intent;
    private JsonElement serverTask=JsonNull.INSTANCE;
    public BuildMaterialWork(BuildProjectData.Project project,JsonObject check,String onlyItem){
        this.project=project;this.onlyItem=onlyItem;owner=HubCloudApi.text(check,"owner","");scope=project.scope();
        demand=BuildMaterialPlan.counts(check.getAsJsonObject("materials"));baseline=Map.copyOf(GhastSupply.ids(GhastInventory.counts(true)));
        deadline=System.currentTimeMillis()+300000;
    }
    public String projectId(){return project.id();}
    public boolean done(){return done;}
    public String status(){return status;}
    public void stop(){stopRequested=true;if(intent==null)end("合成队列已停止");else status="正在核对当前合成；核对后停止，不再提交下一项";}
    public void tick(){
        if(done)return;
        try{
            var cloud=FlightClient.instance().warehouse();long now=System.currentTimeMillis();
            if(!scope.equals(BuildProjects.scope())||!cloud.loggedIn()||!owner.equals(cloud.owner())||!owner.equals(cloud.defaultOwner()))throw new IllegalStateException("连接或默认仓库已变化");
            var notice=cloud.lastCraftNotice();
            if(intent!=null&&notice.sequence()>observedReceipt&&notice.item().equals(item)&&notice.owner().equals(owner)){
                observedReceipt=notice.sequence();BuildProjects.log(project,"material_craft_receipt",notice.message(),Map.of("itemId",item,"intent",intent));
                if(notice.kind().error()){
                    if(!BuildMaterialReply.record(project,notice))throw new IllegalStateException("合成原单记录发生变化，请核对");
                    intent=BuildProjects.data().action(project.id()).get("pending").getAsBoolean()?BuildProjects.data().action(project.id()):null;
                    end("机器人合成异常 · "+notice.message()+" · "+HubCraftReply.advice(notice.kind()));return;
                }
                if(notice.kind()==HubCraftReply.Kind.SUCCESS)stage="me";
            }
            if(now>deadline)throw new IllegalStateException("五分钟内未能确认任务结果");
            if(intent==null&&!sameMaterials(demand,baseline,GhastSupply.ids(GhastInventory.counts(true))))throw new IllegalStateException("随身建材发生变化，请重新查询后再合成");
            if(requested||cloud.busy()||now<nextPoll)return;
            if(stage.equals("receipt")){
                if(!cloud.craftPending().isEmpty()){nextPoll=now+1000;return;}
                else stage="me"; // The command may have failed before dispatch; verify stock before any further action.
            }
            if(stage.equals("me")){
                requested=true;
                cloud.buildingRequest("/api/me",null,result->{
                    requested=false;if(done)return;
                    try{serverTask=result.has("active")?result.get("active").deepCopy():JsonNull.INSTANCE;
                        if(!serverTask.isJsonNull()){status="等待云仓当前任务结束";nextPoll=System.currentTimeMillis()+5000;return;}
                        stage="quote";
                    }catch(Exception e){fail(e);}
                },reason->{requested=false;fail(new IllegalStateException(reason));});return;
            }
            if(stage.equals("quote")){
                var body=request(demand,baseline,cloud);if(body.getAsJsonArray("items").isEmpty()){end("随身材料已覆盖需求，无需合成");return;}
                requested=true;
                cloud.buildingRequest("/api/action/withdraw/plan",body,result->{requested=false;if(done)return;try{quoted(result,cloud);}catch(Exception e){fail(e);}},reason->{requested=false;fail(new IllegalStateException(reason));});
            }
        }catch(Exception e){fail(e);}
    }
    private void quoted(JsonObject quote,HubWarehouse cloud)throws Exception {
        if(!scope.equals(BuildProjects.scope())||!owner.equals(cloud.owner())||!owner.equals(cloud.defaultOwner()))throw new IllegalStateException("查询期间连接或默认仓库变化");
        if(!GhastQuote.current(HubCloudApi.array(quote,"requests"),demand,baseline))throw new IllegalStateException("材料预览与工程需求不一致");
        var rows=BuildMaterialPlan.parse(demand,baseline,quote);
        if(intent!=null){
            var target=rows.stream().filter(r->r.itemId().equals(item)).findFirst().orElseThrow();
            boolean receipt=cloud.craftReceiptSequence()>receiptSequence;
            if(target.missing()>0&&!receipt)throw new IllegalStateException("未收到完成回执，库存仍有缺口；请在原料页核对原任务");
            resolve(target.missing()==0?"covered":"completed_with_shortage",receipt?cloud.lastCraftReceipt():"云仓需求已覆盖，未推断实际合成数量");
            completedItems.add(item);
            if(target.missing()>0){end("合成已结束但库存仍不足，请重新查询；未重复提交");return;}
            if(stopRequested||!onlyItem.isEmpty()||!sameMaterials(demand,baseline,GhastSupply.ids(GhastInventory.counts(true)))){end("当前任务已核对，队列停止");return;}
        }
        // Preserve the freshest quantities for the material page, including unavailable rows.
        var saved=BuildProjects.data().check(project.id());saved.add("warehouseQuote",quote.deepCopy());saved.add("inventoryBaseline",new Gson().toJsonTree(baseline));saved.add("serverTask",serverTask);saved.addProperty("materialsFresh",true);saved.remove("refreshError");saved.addProperty("materialsQueriedAt",Instant.now().toString());BuildProjects.materialQuote(project,saved);
        if(rows.stream().anyMatch(r->r.missing()>0&&completedItems.contains(r.itemId()))){end("此前核对足够的材料再次缺少，可能有其他库存消耗；请重新查询，未循环合成");return;}
        if(stopRequested){end("合成队列已停止");return;}
        var next=rows.stream().filter(r->r.craftable(owner)&&(onlyItem.isEmpty()||onlyItem.equals(r.itemId()))).findFirst().orElse(null);
        if(next==null){end(rows.stream().anyMatch(r->r.missing()>0)?"能合成的项目已处理；仍有材料需补货，请查看缺口或发送 QQ 提醒":"材料需求已覆盖");return;}
        if(!sameMaterials(demand,baseline,GhastSupply.ids(GhastInventory.counts(true))))throw new IllegalStateException("查询期间随身建材发生变化，请重新查询");
        item=next.itemId();long amount=Math.min(next.missing(),1_000_000);
        var nextIntent=BuildMaterialReply.intent(project,owner,item,amount,"material-page");
        nextIntent.add("preview",new Gson().toJsonTree(next));
        BuildProjects.data().action(project.id(),nextIntent);intent=nextIntent; // Durable before command dispatch, including a crash inside craft().
        BuildProjects.log(project,"material_craft_intent","提交云仓合成",Map.of("intent",intent.deepCopy()));
        observedReceipt=receiptSequence=cloud.craftReceiptSequence();cloud.craft(item,amount);deadline=System.currentTimeMillis()+300000;stage="receipt";status="等待合成并核对库存 · "+item+" ×"+amount;
    }
    private void resolve(String outcome,String message)throws Exception {
        var completed=intent.deepCopy();completed.addProperty("pending",false);completed.addProperty("outcome",outcome);completed.addProperty("resolvedAt",Instant.now().toString());completed.addProperty("message",message);
        BuildProjects.data().action(project.id(),completed);BuildProjects.log(project,"material_craft_resolved",message,Map.of("action",completed));intent=null;
    }
    private void fail(Exception e){BuildProjects.log(project,"material_queue_failed",FlightClient.message(e),Map.of("pending",intent!=null));end("合成已停止 · "+FlightClient.message(e)+(intent==null?"":"；原任务结果待核对，没有重发"));}
    private void end(String text){if(done)return;done=true;status=text;FlightClient.instance().warehouse().buildingStopped();BuildProjects.log(project,"material_queue_stopped",text,Map.of("pending",intent!=null));GhastBuilder.report(text);}
    public static boolean sameMaterials(Map<String,Long> demand,Map<String,Long> a,Map<String,Long> b){return demand.keySet().stream().allMatch(id->Objects.equals(a.getOrDefault(id,0L),b.getOrDefault(id,0L)));}
    public static JsonObject request(Map<String,Long> demand,Map<String,Long> carried,HubWarehouse cloud){
        var body=new JsonObject();body.addProperty("ownerUuid",cloud.owner());body.addProperty("targetUsername",cloud.selfName());var items=new JsonArray();
        demand.forEach((id,n)->{long needed=n-carried.getOrDefault(id,0L);if(needed>0){var row=new JsonObject();row.addProperty("item",id);row.addProperty("amount",needed);items.add(row);}});body.add("items",items);return body;
    }
}
