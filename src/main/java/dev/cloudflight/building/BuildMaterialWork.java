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
    private final Map<String,String> skipped=new LinkedHashMap<>();
    private final BuildCraftDependencies dependencies=new BuildCraftDependencies();
    private Map<String,Long> plannedInputs=Map.of(),missingBefore=Map.of();
    private boolean done,requested,stopRequested,manualAcknowledgement;
    private long nextPoll,deadline,receiptSequence,observedReceipt;
    private int readRetries;
    private String status="正在重新核对材料",stage="me",item="",lastVerifiedItem="";
    private JsonObject intent;
    private String taskProgress="",operationId="",itemName="";
    private long confirmedBatches=-1,stored=-1;
    private boolean originalOnly;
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
        if(!check.has("materials")){check=check.deepCopy();check.add("materials",new JsonObject());}
        var work=new BuildMaterialWork(project,check,item);
        if(!intent.has("pending")||!intent.get("pending").getAsBoolean()||!work.owner.equals(HubCloudApi.text(intent,"owner",""))||
            !project.sourceSha256().equals(HubCloudApi.text(intent,"sourceSha256",""))||item.isBlank()||HubCloudApi.number(intent,"amount",0)<=0)
            throw new IllegalStateException("原合成记录与当前建筑或仓库不一致");
        work.originalOnly=work.demand.getOrDefault(item,0L)<=work.baseline.getOrDefault(item,0L);
        work.intent=intent;
        work.item=item;
        work.stopRequested=true;
        work.manualAcknowledgement=manual;
        work.observedReceipt=FlightClient.instance().warehouse().craftReceiptSequence();
        work.status="正在查询本人任务并核对原合成库存";return work;
    }
    public boolean done(){return done;}
    public boolean ownsRobot(){return reserved&&!done;}
    public String status(){return status+(!done&&!skipped.isEmpty()?" · 本轮跳过 "+skipped.size()+" 种":"");}
    private boolean batch(){return onlyItem.isEmpty()&&!stopRequested&&demand.size()>1;}
    private void skip(String reason){
        skipped.put(item,itemName+" · "+reason);
        BuildProjects.log(project,"material_item_skipped",reason,Map.of("itemId",item,"skipped",skipped.size()));
        GhastBuilder.report("本轮跳过 "+skipped.get(item));
        status="正在核对其余材料";deadline=System.currentTimeMillis()+300000;
    }
    private void finishQueue(List<BuildMaterialPlan.Material> rows){
        long missing=rows.stream().filter(r->r.missing()>0).count();
        if(missing==0){end("材料需求已覆盖");return;}
        if(skipped.isEmpty()){end("能合成的项目已处理，仍有 "+missing+" 种材料缺货");return;}
        var first=skipped.values().iterator().next();
        end("本轮已核实 "+completedItems.size()+" 种，跳过 "+skipped.size()+" 种，仍缺 "+missing+" 种 · "+first);
    }
    public void stop(){stopRequested=true;if(intent==null)end("合成队列已停止");else status="正在核对当前合成；核对后停止，不再提交下一项";}
    public void tick(){
        if(done)return;
        try{
            var cloud=FlightClient.instance().warehouse();long now=System.currentTimeMillis();
            if(!scope.equals(BuildProjects.scope())||!cloud.loggedIn()||!owner.equals(cloud.owner())||!owner.equals(cloud.defaultOwner()))throw new IllegalStateException("连接或默认仓库已变化");
            if(now>deadline && !reserved)throw new IllegalStateException("等待原取货单核对超过五分钟，未提交合成");
            if(!reserved){
                if(GhastBuilder.active()&&GhastBuilder.pendingOrder()){status="等待施工当前取货单核对完成，再准备本建筑材料";return;}
                reserved=true;deadline=now+300000;
            }
            var notice=cloud.lastCraftNotice();
            if(intent!=null&&notice.sequence()>observedReceipt&&notice.item().equals(item)&&notice.owner().equals(owner)&&BuildMaterialReply.matches(intent,notice)){
                observedReceipt=notice.sequence();BuildProjects.log(project,"material_craft_receipt",notice.message(),Map.of("itemId",item,"intent",intent));
                if(notice.kind().error()){
                    if(!BuildMaterialReply.record(project,notice))throw new IllegalStateException("合成原单记录发生变化，请核对");
                    intent=BuildProjects.data().action(project.id()).get("pending").getAsBoolean()?BuildProjects.data().action(project.id()):null;
                    if(intent==null&&batch()&&HubCraftReply.itemFailure(notice.message())){
                        skip(notice.message());stage="me";nextPoll=0;readRetries=0;return;
                    }
                    end("机器人合成异常 · "+notice.message()+" · "+HubCraftReply.advice(notice.kind()));return;
                }
                if(notice.kind()==HubCraftReply.Kind.SUCCESS){
                    if(!BuildMaterialReply.record(project,notice))throw new IllegalStateException("合成原单记录发生变化，请核对");
                    intent=BuildProjects.data().action(project.id());stage="me";deadline=now+300000;status="已收到合成完成回执，正在核对云仓库存";
                }
            }
            if(now>deadline)throw new IllegalStateException("五分钟内未确认合成进展或回仓结果，请核对原任务");
            if(intent==null&&!sameInventory())throw new IllegalStateException("随身建材发生变化，请重新查询后再合成");
            if(requested||cloud.busy()||now<nextPoll)return;
            if(stage.equals("receipt")){
                stage="me";
            }
            if(stage.equals("me")){
                requested=true;
                cloud.buildingRequest("/api/me",null,result->{
                    requested=false;if(done)return;readRetries=0;
                    try{
                        if(!HubCloudApi.hasTaskState(result))throw new IllegalStateException("无法核实本人任务状态，保留原单");
                        serverTask=result.get("active").deepCopy();
                        if(!serverTask.isJsonNull()){
                            var task=serverTask.getAsJsonObject();String phase=HubCloudApi.text(task,"phase","");
                            status=phase.equals("queued")?"合成正在排队":"云仓正在处理本人任务，等待合成或恢复回仓";
                            observeProgress(task,cloud.selfName());stage="receipt";nextPoll=System.currentTimeMillis()+3000;return;
                        }
                        stage=intent==null?"quote":"verify";
                    }catch(Exception e){fail(e);}
                },reason->{requested=false;readFailed(reason);});return;
            }
            if(stage.equals("quote")||stage.equals("verify")){
                // Preview allocates shared ingredients in request order. Keep skipped
                // lines in stock counts but let other recipes use those inputs first.
                var ordered=new LinkedHashMap<>(demand);
                if(stage.equals("quote"))for(String id:skipped.keySet()){ordered.remove(id);ordered.put(id,demand.get(id));}
                var body=originalOnly?request(Map.of(item,HubCloudApi.number(intent,"amount",0)),Map.of(),cloud):request(ordered,baseline,cloud);
                if(body.getAsJsonArray("items").isEmpty()){end("随身材料已覆盖需求，无需合成");return;}
                boolean stockOnly=stage.equals("verify");String route=stockOnly?"/api/inventory/query":"/api/action/withdraw/plan";long began=System.nanoTime();
                BuildProjects.log(project,"material_query_started",stockOnly?"只读核对已合成材料库存":"规划后续材料合成",Map.of("stage",stage,"route",route,"items",body.getAsJsonArray("items").size(),"retry",readRetries));requested=true;
                cloud.buildingRequest(route,body,result->{requested=false;if(done)return;readRetries=0;try{
                    BuildProjects.log(project,"material_query_completed",stockOnly?"已收到材料库存核对结果":"已收到材料合成计划",Map.of("stockOnly",stockOnly,"elapsedMs",(System.nanoTime()-began)/1_000_000));quoted(result,cloud,stockOnly);
                }catch(Exception e){fail(e);}},reason->{requested=false;readFailed(reason);});
            }
        }catch(Exception e){fail(e);}
    }
    private void observeProgress(JsonObject task,String self){
        String type=HubCloudApi.text(task,"type","craft");
        if(intent==null || !(type.equals("craft")||type.equals("craft_recovery"))
                || !HubCloudApi.text(task,"username",self).equalsIgnoreCase(self)
                || !HubCloudApi.text(task,"itemId",item).equals(item)
                || !HubCloudApi.text(task,"ownerUuid",owner).equals(owner))return;
        String id=HubCloudApi.text(task,"operationId","");
        if(!operationId.isEmpty()&&!operationId.equals(id))return;
        if(!id.isEmpty())operationId=id;
        // The server counts committed batches across the whole group, including recovered parts.
        long batches=HubCloudApi.number(task,"confirmedBatches",-1);
        if(!id.isEmpty()&&batches>=0){
            long delivered=HubCloudApi.number(task,"stored",0);
            if(batches>confirmedBatches||delivered>stored){
                confirmedBatches=Math.max(confirmedBatches,batches);stored=Math.max(stored,delivered);
                deadline=System.currentTimeMillis()+300000;
            }
            status=(type.equals("craft_recovery")?"核对原合成":"合成中")+" · "+(itemName.isBlank()?item:itemName)+" · 已确认 "+confirmedBatches+" 批 · 已回仓 "+stored+"/"+HubCloudApi.number(intent,"amount",0);
            return;
        }
        if(confirmedBatches>=0||type.equals("craft_recovery"))return;
        var stable=new JsonObject();
        for(var source:List.of(task,task.has("progress")&&task.get("progress").isJsonObject()?task.getAsJsonObject("progress"):new JsonObject()))
            for(String key:List.of("phase","batchIndex","stepIndex","nextTrigger","produced","stored"))
                if(source.has(key)&&source.get(key).isJsonPrimitive())stable.add(key,source.get(key));
        if(stable.size()==0)return;
        String progress=stable.toString();
        if(!progress.equals(taskProgress)){taskProgress=progress;deadline=System.currentTimeMillis()+300000;}
    }
    private void readFailed(String reason){
        if(done)return;
        boolean temporary=reason.startsWith("云仓连接失败：")||reason.contains("请求超时")||reason.contains("request timed out")
                ||reason.matches("(?s).*HTTP (408|429|5[0-9]{2})\\b.*");
        if(temporary&&readRetries<3){
            long delay=5000L<<readRetries;readRetries++;nextPoll=System.currentTimeMillis()+delay;
            status="云仓查询暂时失败，"+(delay/1000)+" 秒后继续核对（"+readRetries+"/3）";
            BuildProjects.log(project,"material_query_retry",reason,Map.of("stage",stage,"retry",readRetries,"delayMs",delay,"pending",intent!=null));return;
        }
        fail(new IllegalStateException(reason));
    }
    private void quoted(JsonObject quote,HubWarehouse cloud,boolean stockOnly)throws Exception {
        if(!scope.equals(BuildProjects.scope())||!owner.equals(cloud.owner())||!owner.equals(cloud.defaultOwner()))throw new IllegalStateException("查询期间连接或默认仓库变化");
        if(intent!=null){
            var current=BuildProjects.data().action(project.id());
            if(!HubCloudApi.flag(current,"pending")||!HubCloudApi.text(current,"requestId","").equals(HubCloudApi.text(intent,"requestId","")))
                throw new IllegalStateException("原合成单已变化，请重新查询");
            intent=current;
            if("recovery_required".equals(HubCloudApi.text(intent,"outcome",""))&&!manualAcknowledgement)
                throw new IllegalStateException("原合成需要核对回仓，请确认机器人恢复结果后再手动核对");
        }
        if(originalOnly){
            // The current material window no longer needs this line. Never overwrite its quote with the old one.
            var original=Map.of(item,HubCloudApi.number(intent,"amount",0));
            if(!GhastQuote.current(HubCloudApi.array(quote,"requests"),original,Map.of()))throw new IllegalStateException("原合成物品库存查询结果不匹配");
            boolean covered=BuildMaterialPlan.parse(original,Map.of(),quote).stream().anyMatch(row->row.itemId().equals(item)&&row.missing()==0);
            if(!covered&&!manualAcknowledgement&&!"completion_unverified".equals(HubCloudApi.text(intent,"outcome","")))
                throw new IllegalStateException("当前清单已无需原材料，原单结果仍待手动核对，未重新合成");
            resolve(covered?"covered":manualAcknowledgement?"manually_acknowledged":"completed_with_shortage","已查原物品库存并确认本人无运行任务，未推断实际合成量");
            end("原任务已核对结束，当前无需再合成该物品");return;
        }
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
            if(target.missing()>0){
                if(!batch()){end("原任务已核对结束，库存仍不足，请重新查询，未重复提交");return;}
                skip("原单已结束，核实库存仍缺 "+target.missing()+" 件，未重复下单");
            }else{
                completedItems.add(item);
                lastVerifiedItem=item;
            }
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
            finishQueue(rows);return;
        }
        var next=dependencies.next(rows.stream().filter(row->!skipped.containsKey(row.itemId())).toList(),owner,onlyItem);
        if(next==null){finishQueue(rows);return;}
        if(!sameInventory())throw new IllegalStateException("查询期间随身建材发生变化，请重新查询");
        item=next.itemId();itemName=next.name();long amount=Math.min(next.missing(),1_000_000);
        plannedInputs=BuildCraftDependencies.inputs(quote,item);var deficits=new HashMap<String,Long>();for(var row:rows)deficits.put(row.itemId(),row.missing());missingBefore=Map.copyOf(deficits);
        var nextIntent=BuildMaterialReply.intent(project,owner,item,amount,"material-page");
        nextIntent.add("preview",new Gson().toJsonTree(next));
        nextIntent.add("plannedInputs",new Gson().toJsonTree(plannedInputs));nextIntent.add("shortagesBefore",new Gson().toJsonTree(missingBefore));
        BuildProjects.data().action(project.id(),nextIntent);intent=nextIntent; // Durable before command dispatch, including a crash inside craft().
        BuildProjects.log(project,"material_craft_intent","提交云仓合成",Map.of("intent",intent.deepCopy()));
        observedReceipt=receiptSequence=cloud.craftReceiptSequence();taskProgress=operationId="";confirmedBatches=stored=-1;cloud.craft(item,amount,itemName,intent.get("requestId").getAsString());deadline=System.currentTimeMillis()+300000;stage="receipt";status="等待合成并核对库存 · "+itemName+" ×"+amount;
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
