package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.*;
import java.time.Instant;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.Item;

/** Bounded client-thread scan and read-only warehouse quote. Never mounts, crafts or withdraws. */
public final class BuildStartCheck {
    public record Row(String state,String name,String detail) {}
    private final BuildProjectData.Project project;
    private final String scope,owner;
    private final List<Row> rows=new ArrayList<>();
    private final long began=System.currentTimeMillis();
    private GhastProjectionPlan plan;
    private AutoCloseable projection;
    private boolean done,requested,needsCraft,cancelled,meRead,materialsComplete;
    private String status="正在检查开工条件";
    private Map<Item,Long> demand=Map.of(),inventory=Map.of();
    private JsonObject quote=new JsonObject();
    private JsonElement serverTask=JsonNull.INSTANCE;
    public BuildStartCheck(BuildProjectData.Project project){
        this.project=project;scope=BuildProjects.scope();owner=FlightClient.instance().warehouse().owner();
    }
    public String projectId(){return project.id();}
    public boolean done(){return done;}
    public String status(){return status;}
    public List<Row> rows(){return List.copyOf(rows);}
    public void cancel(){if(!done){cancelled=true;rows.add(new Row("提示","检测已取消","没有提交取货、合成或放置操作"));finish();}}
    private void row(boolean pass,String name,String detail){rows.add(new Row(pass?"通过":"未通过",name,detail));}
    public void tick(){
        if(done)return;
        try{
            var mc=Minecraft.getInstance();
            if(mc.player==null || mc.level==null || !scope.equals(BuildProjects.scope()))throw new IllegalStateException("服务器或角色已变化，请重新检测");
            if(BuildProjects.selected()==null || !BuildProjects.selected().id().equals(project.id()))throw new IllegalStateException("所选建筑已变化，请重新检测");
            if(GhastBuilder.active())throw new IllegalStateException("已经开始施工，本次检测已结束");
            if(System.currentTimeMillis()-began>60000)throw new IllegalStateException("检测超过一分钟，尚未得到完整结果，请查看云仓状态后重试");
            if(plan==null){
                row(project.dimension().equals(FlightClient.instance().dimension()),"服务器与维度",project.dimension());
                var gear=GhastEquipment.read(mc.player);boolean back=project.unresolvedOrder() && gear.onBack() && project.mount().equals(String.valueOf(gear.mount()));
                row(gear.driver()||back,"乐魂位置",gear.pose());row(gear.harness(),"挽具附魔","需要安宁 I、稚形 III");row(gear.chest(),"胸部装备","需要延展 IV 胸甲或鞘翅");row(mc.player.blockInteractionRange()>=6.49,"实际交互距离",String.format(Locale.ROOT,"%.2f / 6.50 格",mc.player.blockInteractionRange()));
                if(mc.player.getVehicle() instanceof HappyGhast g){row(g.isNoAi(),"乐魂稳定状态","服务器应关闭乐魂 AI");row(g.getBoundingBox().getXsize()<=2.1 && g.getBoundingBox().getZsize()<=2.1,"乐魂体型","检测稚形缩小效果");row(g.isAlive()&&!g.isOnFire()&&!g.isInWall(),"乐魂安全","生命值 "+g.getHealth()+" / "+g.getMaxHealth());}
                row(mc.player.getHealth()>=10 && mc.player.getFoodData().getFoodLevel()>6,"角色安全","生命值 "+mc.player.getHealth()+" · 饥饿值 "+mc.player.getFoodData().getFoodLevel());
                row(mc.player.containerMenu==mc.player.inventoryMenu && mc.player.containerMenu.getCarried().isEmpty(),"背包窗口与光标","关闭容器，鼠标上无物品");
                var cloud=FlightClient.instance().warehouse();row(cloud.loggedIn(),"云仓登录",cloud.status());row(!cloud.owner().isBlank() && cloud.owner().equals(cloud.defaultOwner()),"默认仓库","当前仓库与游戏默认仓库必须一致");
                row(!FlightClient.instance().flying()&&!FlightClient.instance().repairing(),"其他自动任务","开工前停止自动飞行与自动修装备");row(cloud.craftPending().isEmpty(),"云仓合成回执","原合成任务必须已完成核对；未确认时不能重复下单");
                for(String blocker:BuildProjects.blockers())rows.add(new Row("未通过","开工条件",blocker));
                if(!project.dimension().equals(FlightClient.instance().dimension())){finish();return;}
                projection=BuildProjects.restoreForCheck(project.id());plan=new GhastProjectionPlan();rows.add(new Row("通过","投影绑定","按工程位置与变换临时核算，检测后恢复原投影状态"));
            }
            if(!plan.done()){plan.tick();status=plan.progress();if(!plan.done())return;}
            if(requested)return;requested=true;
            if(FlightClient.instance().warehouse().busy()){requested=false;status="等待云仓当前请求结束，再完成检测";return;}
            if(!meRead){
                var cloud=FlightClient.instance().warehouse();if(!cloud.loggedIn()){row(false,"云仓连接","尚未登录云仓，不能确认在线状态");finish();return;}
                status="核对云仓在线状态与当前任务";
                cloud.buildingRequest("/api/me",null,result->{if(done)return;meRead=true;requested=false;row(true,"云仓连接","已收到云仓在线状态与本人任务查询结果");serverTask=result.has("active")?result.get("active").deepCopy():JsonNull.INSTANCE;if(!serverTask.isJsonNull())rows.add(new Row("提示","云仓当前任务","当前已有任务，合成和施工前仍需等待或核对"));},reason->{if(!done){row(false,"云仓连接",reason);finish();}});return;
            }
            BuildProjects.recordMaterials(plan);
            row(plan.unknown()==0 && plan.unknownCost()==0,"完整现场核算",plan.progress()+" · "+plan.omissions());
            int slots=GhastInventory.constructionSlots(plan.buildItems(),BuildProjects.data().firstStart(project.id()));
            row(project.unresolvedOrder() || slots>=27,"建材空间",(BuildProjects.data().firstStart(project.id())?"首次按空格计算":"恢复时计入已有本工程建材")+" · "+slots+" / 27 格"+(project.unresolvedOrder()?"；原单先核对，后续再检查空间":""));
            if(project.unresolvedOrder()){rows.add(new Row("提示","原取货单","继续时先在原乐魂背顶核对原单，不会在检测时新取货"));finish();return;}
            var needed=new LinkedHashMap<Item,Long>();for(var layer:plan.materials().values())layer.forEach((item,n)->needed.merge(item.item().value(),n,Long::sum));demand=needed;inventory=GhastInventory.counts(true);
            var cloud=FlightClient.instance().warehouse();if(!cloud.loggedIn() || !owner.equals(cloud.owner())){row(false,"云仓材料","云仓未登录或所选仓库变化，请重新选择默认仓库后检测");finish();return;}
            JsonObject body=GhastStock.request(demand,cloud);
            if(body.getAsJsonArray("items").isEmpty()){materialsComplete=true;row(true,"云仓材料","现有随身材料已覆盖剩余需求，或建筑已完成");finish();return;}
            status="正在只读查询云仓材料缺口";
            cloud.buildingRequest("/api/action/withdraw/plan",body,result->{
                if(done)return;
                try{
                    if(!scope.equals(BuildProjects.scope()) || !owner.equals(cloud.owner()) || !inventory.equals(GhastInventory.counts(true)))throw new IllegalStateException("检测期间服务器、仓库或背包发生变化，请重新检测");
                    quote=result.deepCopy();
                    if(!GhastQuote.current(HubCloudApi.array(result,"requests"),GhastSupply.ids(demand),GhastSupply.ids(inventory)))throw new IllegalStateException("云仓材料预览与当前需求不一致，请重新检测");
                    needsCraft=nonempty(result.get("shortages"))||nonempty(result.get("shortage"));
                    var materials=BuildMaterialPlan.parse(GhastSupply.ids(demand),GhastSupply.ids(inventory),quote);
                    materialsComplete=true;
                    boolean unavailable=materials.stream().anyMatch(r->r.missing()>0&&!r.craftable(owner));
                    rows.add(new Row(unavailable?"未通过":needsCraft?"提示":"通过","云仓材料",unavailable?"部分缺口暂不能合成，请到原料查询页查看并提醒补货":needsCraft?"缺口存在可执行合成预览；可在原料页一键合成，检测本身不提交任务":"云仓预览可覆盖当前缺口；取货前仍会再次核对"));finish();
                }catch(Exception e){fail(e);}
            },reason->{if(!done){row(false,"云仓材料",reason);finish();}});
        }catch(Exception e){fail(e);}
    }
    private static boolean nonempty(JsonElement value){return value!=null&&!value.isJsonNull()&&(value.isJsonArray()? !value.getAsJsonArray().isEmpty():value.isJsonObject()?!value.getAsJsonObject().isEmpty():true);}
    private void fail(Exception e){row(false,"检测中断",FlightClient.message(e));finish();}
    private void finish(){
        if(projection!=null){try{projection.close();}catch(Exception e){row(false,"投影状态恢复",FlightClient.message(e));}finally{projection=null;}}
        for(String blocker:BuildProjects.blockers())if(rows.stream().noneMatch(r->r.detail().equals(blocker)))rows.add(new Row("未通过","结束前复核",blocker));
        done=true;boolean failed=rows.stream().anyMatch(r->r.state().equals("未通过"));status=cancelled?"检测已取消，结果未完成":failed?"检测未通过，请处理未通过项目":project.unresolvedOrder()?"基础条件已核对，原取货单需先对账":needsCraft?"基础条件通过，材料需合成确认":"开工条件检测通过";
        var result=new JsonObject();result.addProperty("at",Instant.now().toString());result.addProperty("materialsQueriedAt",Instant.now().toString());result.addProperty("materialsComplete",materialsComplete&&!cancelled);result.addProperty("summary",status);result.addProperty("canPrepare",!failed&&!cancelled);result.addProperty("cancelled",cancelled);result.addProperty("materialsNeedCraft",needsCraft);result.addProperty("withdrawalsSubmitted",0);result.addProperty("craftsSubmitted",0);result.add("rows",new Gson().toJsonTree(rows));result.add("warehouseQuote",quote);result.add("serverTask",serverTask);result.addProperty("sourceSha256",project.sourceSha256());result.addProperty("owner",owner);result.addProperty("scope",scope);result.add("inventoryBaseline",new Gson().toJsonTree(GhastSupply.ids(inventory)));
        if(plan!=null&&plan.done()){result.addProperty("totalTargets",plan.totalTargets());result.addProperty("remaining",plan.targets().values().stream().mapToLong(Map::size).sum());result.addProperty("unknown",plan.unknown());result.addProperty("unknownCost",plan.unknownCost());result.add("materials",new Gson().toJsonTree(GhastSupply.ids(demand)));}
        try{BuildProjects.checked(project,result);if(!GhastBuilder.active())FlightClient.instance().warehouse().buildingStopped();}finally{plan=null;}
    }
}
