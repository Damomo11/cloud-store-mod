package dev.cloudflight.ui.building;

import dev.cloudflight.*;
import dev.cloudflight.building.*;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import dev.cloudflight.ui.warehouse.RestockReminderModal;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Material demand and server craft previews for one saved building. No implicit orders. */
public final class BuildMaterialsModal implements ModalDialog {
    private final String id;
    private int page,rows=1;
    private String error="",revision="";
    private HubShellScreen shell;
    private Runnable returnAction;
    private void back(){if(returnAction!=null)returnAction.run();else shell.openModal(this);}
    public static void inspect(HubShellScreen shell,String id,String item){var page=new BuildMaterialsModal(id);page.shell=shell;page.returnAction=shell::closeModal;var row=BuildProjects.materialRows(id).stream().filter(r->r.itemId().equals(item)).findFirst().orElseThrow();page.showMaterial(row);}
    public static void confirmOriginal(HubShellScreen shell,String id){var page=new BuildMaterialsModal(id);page.shell=shell;page.returnAction=shell::closeModal;page.confirmOriginal();}
    public BuildMaterialsModal(String id){this.id=id;}
    @Override public String title(){var p=BuildProjects.data().get(id);return (p==null?"建筑":p.name())+" · 原料查询";}
    @Override public int preferredWidth(){return 580;}
    @Override public int preferredHeight(){return 400;}
    private List<BuildMaterialPlan.Material> materials(){try{return BuildProjects.materialRows(id);}catch(Exception e){error=FlightClient.message(e);return List.of();}}
    private boolean querying(){var job=BuildProjects.checking();return job!=null&&!job.done()&&job.projectId().equals(id);}
    private void attempt(Runnable action){try{action.run();error="";shell.rebuildPreservingFocus();}catch(RuntimeException e){error=FlightClient.message(e);}}
    @Override public void init(HubShellScreen shell,int x,int y,int w,int h){
        this.shell=shell;int unit=(w-32)/3;var cloud=FlightClient.instance().warehouse();var list=materials();
        var checked=BuildProjects.data().check(id);boolean complete=BuildProjects.reusableCheck(id)&&BuildCheckCache.stock(checked,BuildProjects.data().get(id).scope(),cloud.owner())&&BuildProjects.metric(checked,"unknown")==0&&BuildProjects.metric(checked,"unknownCost")==0;
        var query=shell.button("刷新材料",x+10,y+4,unit,20,HubButton.Variant.SECONDARY,()->{try{BuildProjects.prepareCheck();error="";shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}});query.active=!BuildProjects.materialBusy()&&!querying();query.tooltip("复用已核算现场，只更新本地条件和云仓材料；首次或现场进度变化时才重新核算");
        var craft=shell.button("一键合成",x+16+unit,y+4,unit,20,HubButton.Variant.PRIMARY,()->craft(""));craft.active=complete&&cloud.loggedIn()&&!cloud.busy()&&!querying()&&!BuildProjects.materialBusy()&&!BuildProjects.materialPending(id)&&list.stream().anyMatch(r->r.craftable(cloud.owner()));craft.tooltip(complete?"重新查询后逐项交给云仓机器人合成；不会取货，也不在玩家背包中合成":"请先完整查询原料；未加载区域和未知用料不能跳过");
        var stop=shell.button("停止合成",x+22+2*unit,y+4,unit,20,HubButton.Variant.GHOST,()->attempt(BuildProjects::stopMaterialWork));stop.active=BuildProjects.materialBusy();stop.tooltip("停止后续项目；已提交的合成仍需核对结果");
        rows=Math.max(1,(h-116)/34);page=Math.clamp(page,0,Math.max(0,(list.size()-1)/rows));
        for(int i=0;i<rows&&page*rows+i<list.size();i++){
            var row=list.get(page*rows+i);int at=y+78+i*34;
            shell.button(display(row)+" · "+BuildMaterialPlan.description(row,cloud.owner()),x+10,at,w-20,20,HubButton.Variant.SECONDARY,()->showMaterial(row)).tooltip(row.itemId()+"\n点击查看原料消耗、单项合成或 QQ 缺料提醒");
        }
        if(BuildProjects.materialPending(id)&&!BuildProjects.materialBusy())shell.button("核对原任务",x+10,y+h-28,88,20,HubButton.Variant.SECONDARY,this::confirmOriginal);
        else shell.button("返回开工检测",x+10,y+h-28,96,20,HubButton.Variant.SECONDARY,()->shell.openModal(new BuildInfoModal(id,BuildInfoModal.Mode.CHECK)));
        var previous=shell.button("上一页",x+w-110,y+h-28,46,20,HubButton.Variant.GHOST,()->{page--;shell.rebuildPreservingFocus();});previous.active=page>0;
        var next=shell.button("下一页",x+w-58,y+h-28,46,20,HubButton.Variant.GHOST,()->{page++;shell.rebuildPreservingFocus();});next.active=(page+1)*rows<list.size();
    }
    private void craft(String item){try{BuildProjects.craftMaterials(id,item);error="";shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}}
    private static String display(BuildMaterialPlan.Material row){
        if(!row.name().equals(row.itemId()))return row.name();
        try{return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(row.itemId())).getDefaultInstance().getHoverName().getString();}catch(RuntimeException e){return row.itemId();}
    }
    private void showMaterial(BuildMaterialPlan.Material row){shell.openModal(new ModalDialog(){
        private int detailPage,detailRows;
        public String title(){return display(row)+" · 原料明细";}public int preferredWidth(){return 520;}public int preferredHeight(){return 340;}
        public void init(HubShellScreen host,int x,int y,int w,int h){
            int unit=(w-32)/3;var cloud=FlightClient.instance().warehouse();
            host.button("返回原料",x+10,y+h-28,unit,20,HubButton.Variant.GHOST,BuildMaterialsModal.this::back);
            var craft=host.button("合成此项",x+16+unit,y+h-28,unit,20,HubButton.Variant.PRIMARY,()->{BuildMaterialsModal.this.craft(row.itemId());if(error.isEmpty())BuildMaterialsModal.this.back();});craft.active=!BuildProjects.materialBusy()&&!BuildProjects.materialPending(id)&&BuildProjects.reusableCheck(id)&&BuildCheckCache.stock(BuildProjects.data().check(id),BuildProjects.data().get(id).scope(),cloud.owner())&&row.craftable(cloud.owner());
            var remind=host.button("QQ 缺料提醒",x+22+2*unit,y+h-28,unit,20,HubButton.Variant.SECONDARY,()->{
                host.openModal(new RestockReminderModal(cloud,row.itemId(),display(row),"",Math.min(row.missing(),1_000_000_000L),"shortage",(requestId,amount)->{
                    var p=BuildProjects.data().get(id);if(p!=null){var data=new LinkedHashMap<String,Object>();data.put("requestId",requestId);data.put("itemId",row.itemId());data.put("amount",amount);data.put("group","1036983671");BuildProjects.log(p,"material_qq_reminder_sent","QQ群缺料提醒发送成功",data);}
                },BuildMaterialsModal.this::back));
            });remind.active=row.missing()>0&&!BuildProjects.materialBusy();
            detailRows=Math.max(1,(h-62)/12);
            host.button("上一页",x+10,y+h-54,60,18,HubButton.Variant.GHOST,()->detailPage=Math.max(0,detailPage-1));
            host.button("下一页",x+w-70,y+h-54,60,18,HubButton.Variant.GHOST,()->detailPage++);
        }
        public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
            var text=new ArrayList<String>();text.add(row.itemId());text.add("工程剩余需求 "+row.required()+" · 随身已有 "+row.carried());text.add("云仓可覆盖 "+row.warehouse()+" · 仍缺 "+row.missing());text.add(BuildMaterialPlan.description(row,FlightClient.instance().warehouse().owner()));
            text.add("云仓可覆盖为本次分配量，包含盒内材料；不是云仓总库存。");
            if(!row.ingredients().isEmpty()){text.add("服务器合成计划消耗的现有原料：");row.ingredients().forEach((name,n)->text.add(name+" ×"+n));}else if(row.missing()>0)text.add("服务器未返回可执行原料明细；不能推断具体缺少哪种基础原料。");
            if(!error.isEmpty())text.add("操作未完成 · "+error);var lines=new ArrayList<net.minecraft.util.FormattedCharSequence>();for(String line:text)lines.addAll(hostFont().split(Component.literal(line),w-24));int pages=Math.max(1,(lines.size()+detailRows-1)/detailRows);detailPage=Math.clamp(detailPage,0,pages-1);int at=y+6;
            for(int i=detailPage*detailRows;i<Math.min(lines.size(),(detailPage+1)*detailRows);i++){g.text(hostFont(),lines.get(i),x+12,at,HubTheme.TEXT);at+=12;}
            HubTheme.text(g,hostFont(),(detailPage+1)+" / "+pages,x+80,y+h-49,w-160,HubTheme.MUTED);
        }
    });}
    private net.minecraft.client.gui.Font hostFont(){return shell.fontRenderer();}
    private void confirmOriginal(){shell.openModal(new ModalDialog(){
        public String title(){return "确认原合成任务已结束";}public int preferredWidth(){return 430;}public int preferredHeight(){return 220;}
        public void init(HubShellScreen host,int x,int y,int w,int h){host.button("返回查询",x+10,y+h-28,90,20,HubButton.Variant.GHOST,BuildMaterialsModal.this::back);host.button("确认已结束",x+w-110,y+h-28,100,20,HubButton.Variant.PRIMARY,()->{try{BuildProjects.acknowledgeMaterial(id);error="";BuildMaterialsModal.this.back();}catch(Exception e){error=FlightClient.message(e);}});}
        public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){int at=y+7;for(var line:hostFont().split(Component.literal("先查询原料，确认机器人没有运行中的原任务。如果材料仍缺，确认后才可重新发起合成。此按钮只解除本地待核对状态，不取消服务器任务。\n"+error),w-24)){if(at>y+h-40)break;g.text(hostFont(),line,x+12,at,HubTheme.TEXT);at+=12;}}
    });}
    @Override public void tick(){var check=BuildProjects.data().check(id);String next=(check.has("materialsQueriedAt")?check.get("materialsQueriedAt").getAsString():"")+querying()+BuildProjects.materialBusy()+BuildProjects.materialPending(id);if(!next.equals(revision)){revision=next;shell.rebuildPreservingFocus();}}
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        var list=materials();var check=BuildProjects.data().check(id);String status=querying()?BuildProjects.checking().status():BuildProjects.materialStatus(id);
        if(!querying()&&!BuildProjects.materialBusy()&&check.has("summary")&&(!check.has("materialsComplete")||!check.get("materialsComplete").getAsBoolean()))status=check.get("summary").getAsString()+"；工程详情中可查看未通过项";
        if(BuildProjects.metric(check,"unknown")>0||BuildProjects.metric(check,"unknownCost")>0)status="核算不完整：未加载 "+BuildProjects.metric(check,"unknown")+" 格，未知用料 "+BuildProjects.metric(check,"unknownCost")+" 格；不能提交合成";
        if(BuildProjects.materialPending(id)&&BuildProjects.data().action(id).has("message"))status=BuildProjects.materialStatus(id);
        if(!error.isEmpty())status=error;
        var wrapped=hostFont().split(Component.literal(status),w-24);for(int i=0;i<Math.min(2,wrapped.size());i++)g.text(hostFont(),wrapped.get(i),x+12,y+31+i*12,error.isEmpty()?HubTheme.TEXT:HubTheme.WARN);
        long missing=list.stream().filter(r->r.missing()>0).count();HubTheme.text(g,hostFont(),list.size()+" 种材料 · 缺 "+missing+" 种 · "+(page+1)+" / "+Math.max(1,(list.size()+rows-1)/rows),x+12,y+60,w-24,HubTheme.MUTED);
        for(int i=0;i<rows&&page*rows+i<list.size();i++){var row=list.get(page*rows+i);HubTheme.text(g,hostFont(),"需 "+row.required()+" · 带 "+row.carried()+" · 仓 "+row.warehouse()+" · 缺 "+row.missing(),x+14,y+100+i*34,w-28,row.missing()>0?HubTheme.WARN:HubTheme.MUTED);}
        if(list.isEmpty()&&!querying())HubTheme.text(g,hostFont(),"先查询完整原料；建筑已完成时可能没有剩余需求。",x+12,y+88,w-24,HubTheme.MUTED);
    }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){page=Math.max(0,page-(int)Math.signum(vertical));shell.rebuildPreservingFocus();return true;}
}
