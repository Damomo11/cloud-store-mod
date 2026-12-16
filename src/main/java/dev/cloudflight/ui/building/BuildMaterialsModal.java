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

/** Material demand, unified craft eligibility, quick item stepping and restock reminders. */
public final class BuildMaterialsModal implements ModalDialog {
    private final String id;
    private int page,rows=1,itemsY;
    private String error="",revision="";
    private HubShellScreen shell;
    private Runnable returnAction;
    private boolean refreshRequested;
    private void back(){if(returnAction!=null)returnAction.run();else shell.openModal(this);}
    public static void inspect(HubShellScreen shell,String id,String item){
        var modal=new BuildMaterialsModal(id);modal.shell=shell;modal.returnAction=shell::closeModal;
        var list=BuildProjects.materialRows(id);
        var row=list.stream().filter(r->r.itemId().equals(item)).findFirst();
        if(row.isPresent())modal.showMaterial(row.get());else shell.openModal(new BuildMaterialsModal(id));
    }
    public static void confirmOriginal(HubShellScreen shell,String id){
        var modal=new BuildMaterialsModal(id);modal.shell=shell;modal.returnAction=shell::closeModal;modal.confirmOriginal();
    }
    /** Single source of truth for whether crafting can start (shared by BuildView and detail modal). */
    public static String craftBlocker(String projectId,String onlyItem){
        var cloud=FlightClient.instance().warehouse();
        if(!cloud.loggedIn())return "请先登录云仓";
        if(cloud.busy())return "云仓正在处理其他请求，请稍候";
        var job=BuildProjects.checking();
        if(job!=null&&!job.done()&&job.projectId().equals(projectId))return "正在检查材料，请等待完成";
        if(BuildProjects.materialBusy())return "已有合成任务正在运行";
        if(BuildProjects.materialPending(projectId))return "请先核对上次合成结果";
        var project=BuildProjects.data().get(projectId);
        if(project==null)return "未选中建筑工程";
        if(project.unresolvedOrder())return "请先继续自动建造，系统会自动检查原取货单";
        var checked=BuildProjects.data().check(projectId);
        if(!BuildCheckCache.matchesMaterialScope(checked,BuildProjects.zonePolicy(projectId)))return "请先按当前备料范围刷新库存";
        boolean stockOk=BuildProjects.reusableCheck(projectId)
            &&BuildProjects.metric(checked,"unknown")==0&&BuildProjects.metric(checked,"unknownCost")==0;
        if(!stockOk)return "请先建立完整现场缓存；合成前会自动刷新云仓库存";
        var list=BuildProjects.materialRows(projectId);
        boolean hasMissing=onlyItem.isEmpty()?list.stream().anyMatch(r->r.missing()>0):list.stream().anyMatch(r->r.itemId().equals(onlyItem)&&r.missing()>0);
        if(!hasMissing)return "当前没有缺少的材料";
        return "";
    }
    static String scopeSummary(String id,boolean brief){
        var policy=BuildProjects.zonePolicy(id);
        if(!policy.scopedMaterials())return "核对整座工程总料";
        var check=BuildProjects.data().check(id);
        if(!BuildProjects.reusableCheck(id))return "前 "+policy.materialZoneCount()+(policy.materialByLayers()?" 层":" 区")+" · 待刷新";
        if(HubCloudApi.flag(check,"materialScopeFallback"))return brief?"小投影 · 全图备料":"小投影未启用分区 · 核对整座工程总料";
        long zones=HubCloudApi.number(check,"materialScopeZones",0);
        String start=HubCloudApi.text(check,"materialStartZone","");
        if(brief&&zones==0)return "无待施工层区";
        if(policy.materialByLayers())return brief?start:HubCloudApi.text(check,"materialScopeSummary",start);
        String range=brief?zones+" 区 · "+HubTheme.compactCount(HubCloudApi.number(check,"materialScopeTargets",0))+" 格"
            :HubCloudApi.text(check,"materialScopeSummary","核对接下来的 "+policy.materialZoneCount()+" 个层区");
        return start.isEmpty()?range:start+" · "+range;
    }
    public BuildMaterialsModal(String id){this.id=id;}
    @Override public String title(){var p=BuildProjects.data().get(id);return (p==null?"建筑":p.name())+" · 材料清单";}
    @Override public int preferredWidth(){return 580;}
    @Override public int preferredHeight(){return 400;}
    private List<BuildMaterialPlan.Material> materials(){try{return BuildProjects.materialRows(id);}catch(Exception e){error=FlightClient.message(e);return List.of();}}
    private boolean querying(){var job=BuildProjects.checking();return job!=null&&!job.done()&&job.projectId().equals(id);}
    private void attempt(Runnable action){try{action.run();error="";shell.rebuildPreservingFocus();}catch(RuntimeException e){error=FlightClient.message(e);}}
    @Override public void init(HubShellScreen shell,int x,int y,int w,int h){
        if(!refreshRequested){
            refreshRequested=true;try{BuildProjects.ensureMaterials(id);}catch(Exception e){error=FlightClient.message(e);}
        }
        this.shell=shell;int unit=(w-32)/3;var cloud=FlightClient.instance().warehouse();var list=materials();
        var query=shell.button("刷新库存",x+10,y+4,unit,20,HubButton.Variant.SECONDARY,()->{try{BuildProjects.prepareCheck();error="";shell.rebuildPreservingFocus();}catch(Exception failure){error=FlightClient.message(failure);}});query.active=!BuildProjects.materialBusy()&&!querying();query.tooltip("按当前备料范围刷新随身与云仓库存");
        String blocker=craftBlocker(id,"");
        var craft=shell.button("一键合成缺料",x+16+unit,y+4,unit,20,HubButton.Variant.PRIMARY,()->craft(""));craft.active=blocker.isEmpty();craft.tooltip(blocker.isEmpty()?"逐项合成并核对回仓，跳过明确失败的材料，继续其余项目。原单未结清时暂停，不自动取货。":blocker);
        var stop=shell.button("停止后续",x+22+2*unit,y+4,unit,20,HubButton.Variant.GHOST,()->attempt(BuildProjects::stopMaterialWork));stop.active=BuildProjects.materialBusy();stop.tooltip("停止后续待合成项；已提交给机器人的任务仍需核对");
        itemsY=91;
        rows=Math.max(1,(h-itemsY-30)/34);page=Math.clamp(page,0,Math.max(0,(list.size()-1)/rows));
        for(int i=0;i<rows&&page*rows+i<list.size();i++){
            var row=list.get(page*rows+i);int at=y+itemsY+i*34;
            var btn=shell.button(display(row)+" · "+BuildMaterialPlan.description(row,cloud.owner()),x+10,at,w-20,20,row.missing()>0?HubButton.Variant.SECONDARY:HubButton.Variant.GHOST,()->showMaterial(row));
            if(row.missing()>0)btn.badge("缺 "+HubTheme.compactCount(row.missing()),row.craftable(cloud.owner())?HubTheme.WARN_BG:HubTheme.DANGER_BG,row.craftable(cloud.owner())?HubTheme.WARN:HubTheme.DANGER);
            else btn.badge("已备齐",HubTheme.SUCCESS_BG,HubTheme.SUCCESS);
            btn.tooltip(row.itemId()+"\n点击查看明细、剔除或替换材料");
        }
        if(BuildProjects.materialPending(id)&&!BuildProjects.materialBusy())shell.button("核对上次合成",x+10,y+h-28,96,20,HubButton.Variant.PRIMARY,this::confirmOriginal);
        else shell.button("关闭",x+10,y+h-28,68,20,HubButton.Variant.GHOST,shell::closeModal);
        var project=BuildProjects.data().get(id);
        if(project!=null&&!project.materialRules().isEmpty()&&w>=300)
            shell.button("材料调整",x+110,y+h-28,68,20,HubButton.Variant.SECONDARY,()->adjustments(shell,id,this::back));
        var previous=shell.button("上一页",x+w-110,y+h-28,46,20,HubButton.Variant.GHOST,()->{page--;shell.rebuildPreservingFocus();});previous.active=page>0;
        var next=shell.button("下一页",x+w-58,y+h-28,46,20,HubButton.Variant.GHOST,()->{page++;shell.rebuildPreservingFocus();});next.active=(page+1)*rows<list.size();
    }
    private void craft(String item){try{BuildProjects.craftMaterials(id,item);error="";shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}}
    public static String display(BuildMaterialPlan.Material row){return displayItem(row.itemId(),row.name());}
    public static String displayItem(String itemId,String fallback){
        if(fallback!=null&&!fallback.isEmpty()&&!fallback.equals(itemId))return fallback;
        try{return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(itemId)).getDefaultInstance().getHoverName().getString();}catch(RuntimeException e){return itemId;}
    }
    private void showMaterial(BuildMaterialPlan.Material row){
        var project=BuildProjects.data().get(id);if(project==null)return;
        var before=project.materialRules();
        boolean edit=project.type()==BuildProjectData.Type.BUILDING;
        shell.openModal(new ModalDialog(){
        private int detailPage,detailRows;
        public String title(){return display(row)+" · 材料明细";}public int preferredWidth(){return 520;}public int preferredHeight(){return 350;}
        private List<BuildMaterialPlan.Material> siblings(){
            var all=new ArrayList<>(materials());
            all.sort(Comparator.comparing((BuildMaterialPlan.Material r)->r.missing()==0).thenComparing(r->r.craftable(FlightClient.instance().warehouse().owner())).thenComparing(BuildMaterialPlan.Material::name));
            var missingOnly=all.stream().filter(r->r.missing()>0).toList();
            return row.missing()>0&&missingOnly.size()>1?missingOnly:all;
        }
        public void init(HubShellScreen host,int x,int y,int w,int h){
            var cloud=FlightClient.instance().warehouse();
            var list=siblings();int idx=-1;for(int i=0;i<list.size();i++)if(list.get(i).itemId().equals(row.itemId())){idx=i;break;}
            int leftEnd=x+10;
            host.button("返回",leftEnd,y+h-28,50,20,HubButton.Variant.GHOST,BuildMaterialsModal.this::back);leftEnd+=54;
            if(list.size()>1&&idx>=0){
                int prevIdx=(idx-1+list.size())%list.size(),nextIdx=(idx+1)%list.size();
                host.button("◀",leftEnd,y+h-28,22,20,HubButton.Variant.GHOST,()->showMaterial(list.get(prevIdx))).tooltip("上一项："+display(list.get(prevIdx)));leftEnd+=25;
                host.button("▶",leftEnd,y+h-28,22,20,HubButton.Variant.GHOST,()->showMaterial(list.get(nextIdx))).tooltip("下一项："+display(list.get(nextIdx)));leftEnd+=26;
            }
            int rightSpace=Math.max(120,x+w-10-leftEnd-6);
            int craftW=Math.min(96,(rightSpace-6)/2),remindW=Math.min(110,rightSpace-craftW-6);
            String blocker=craftBlocker(id,row.itemId());
            var craft=host.button("合成此项",x+w-10-craftW,y+h-28,craftW,20,HubButton.Variant.PRIMARY,()->{BuildMaterialsModal.this.craft(row.itemId());if(error.isEmpty())BuildMaterialsModal.this.back();});
            craft.active=blocker.isEmpty();craft.tooltip(blocker.isEmpty()?"交由云仓机器人合成此缺料；不会自动取货":blocker);
            var remind=host.button("QQ 缺料提醒",x+w-10-craftW-6-remindW,y+h-28,remindW,20,HubButton.Variant.SECONDARY,()->{
                long amountMissing=BuildProjects.materialRows(id).stream().filter(current->current.itemId().equals(row.itemId())).mapToLong(BuildMaterialPlan.Material::missing).findFirst().orElse(0);
                if(amountMissing<=0){host.showMessage("当前范围无该项缺料，请返回材料页刷新",true);return;}
                host.openModal(new RestockReminderModal(cloud,row.itemId(),display(row),"",Math.min(amountMissing,1_000_000_000L),"shortage",(requestId,amount)->{
                    var p=BuildProjects.data().get(id);if(p!=null){var data=new LinkedHashMap<String,Object>();data.put("requestId",requestId);data.put("itemId",row.itemId());data.put("amount",amount);data.put("group","1036983671");BuildProjects.log(p,"material_qq_reminder_sent","QQ群缺料提醒发送成功",data);}
                },()->showMaterial(row)));
            });remind.active=row.missing()>0&&!BuildProjects.materialBusy();
            remind.tooltip(row.missing()>0?"打开补货提醒确认框，发送至 QQ 群":"该材料已备齐，无需补货提醒");
            if(edit){
                String reason=BuildProjects.materialEditBlocker(id);
                if(BuildMaterialRules.blockItem(row.itemId())==null)reason="仅能调整直接放置的方块，不能调整工具和耗材";
                int width=(w-26)/2;
                var omit=host.button("剔除此项",x+10,y+h-53,width,20,HubButton.Variant.WARN,()->{
                    try{BuildProjects.changeMaterial(id,row.itemId(),BuildMaterialRules.OMIT,before);BuildMaterialsModal.this.back();}
                    catch(Exception failure){error=FlightClient.message(failure);host.showMessage(error,true);}
                });
                omit.active=reason.isEmpty();omit.tooltip(omit.active?"本工程所有分区跳过这种方块，保留已放置内容。可在材料调整中还原。":reason);
                var replace=host.button("替换材料",x+16+width,y+h-53,width,20,HubButton.Variant.SECONDARY,
                    ()->host.openModal(new BuildMaterialEditModal(id,row.itemId(),before,()->showMaterial(row))));
                replace.active=reason.isEmpty();replace.tooltip(replace.active?"搜索兼容方块，替换本工程所有分区的这种材料":reason);
            }
            detailRows=Math.max(1,(h-(edit?194:169))/13);
        }
        public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
            var font=hostFont();var cloud=FlightClient.instance().warehouse();
            // Header card with icon and status pill
            HubTheme.panel(g,x+10,y+8,w-20,44,HubTheme.CARD,HubTheme.BORDER);
            HubTheme.icon(g,dev.cloudflight.ui.warehouse.WarehouseCatalog.icon(row.itemId()),x+18,y+16,28);
            String statusText=row.missing()==0?"已备齐":row.craftable(cloud.owner())?"缺 "+HubTheme.compactCount(row.missing())+" · 可合成":"需补货 "+HubTheme.compactCount(row.missing());
            int statusBg=row.missing()==0?HubTheme.SUCCESS_BG:row.craftable(cloud.owner())?HubTheme.WARN_BG:HubTheme.DANGER_BG;
            int statusBorder=row.missing()==0?HubTheme.SUCCESS:row.craftable(cloud.owner())?HubTheme.WARN_BORDER:HubTheme.DANGER_BORDER;
            int statusFg=row.missing()==0?HubTheme.SUCCESS:row.craftable(cloud.owner())?HubTheme.WARN:HubTheme.DANGER;
            int badgeW=HubTheme.badgeRight(g,font,statusText,x+w-18,y+14,statusBg,statusBorder,statusFg);
            HubTheme.text(g,font,display(row),x+52,y+14,w-78-badgeW,HubTheme.TEXT);
            HubTheme.text(g,font,row.itemId(),x+52,y+30,w-72,HubTheme.MUTED);
            if(h<(edit?172:147))return;
            // 4-column quantity breakdown
            int cols=4,gap=6,cw=(w-20-gap*(cols-1))/cols,sy=y+58;
            String[] labels={"工程还需","随身已有","云仓可分配","仍缺少"};
            long[] vals={row.required(),row.carried(),row.warehouse(),row.missing()};
            int[] valColors={HubTheme.TEXT,row.carried()>0?HubTheme.ACCENT:HubTheme.MUTED,row.warehouse()>0?HubTheme.SUCCESS:HubTheme.MUTED,row.missing()>0?HubTheme.DANGER:HubTheme.SUCCESS};
            for(int i=0;i<cols;i++){
                int cx=x+10+i*(cw+gap);
                HubTheme.panel(g,cx,sy,cw,38,HubTheme.CARD_ALT,HubTheme.BORDER_SUBTLE);
                HubTheme.text(g,font,labels[i],cx+6,sy+6,cw-12,HubTheme.MUTED);
                HubTheme.text(g,font,HubTheme.compactCount(vals[i]),cx+6,sy+21,cw-12,valColors[i]);
            }
            if(edit)HubTheme.text(g,font,"调整作用于本工程所有分区，剔除不拆现有方块，可在材料调整中还原。",x+12,sy+44,w-24,HubTheme.FAINT);
            else HubTheme.text(g,font,"云仓可分配含盒内材料，按本次可用配额计算。",x+12,sy+44,w-24,HubTheme.FAINT);
            if(h<(edit?202:177))return;
            // Craft info / ingredients
            var text=new ArrayList<String>();
            text.add("合成状态 · "+BuildMaterialPlan.description(row,cloud.owner()));
            if(!row.ingredients().isEmpty()){
                text.add("预计消耗云仓原料：");
                row.ingredients().forEach((name,n)->text.add("  • "+displayItem(name,name)+" ×"+HubTheme.compactCount(n)));
            }else if(row.missing()>0){
                text.add("当前暂无服务器合成配方明细；请先登录云仓刷新，或直接通知群里补货。");
            }
            if(!error.isEmpty())text.add("操作未完成 · "+error);
            var lines=new ArrayList<net.minecraft.util.FormattedCharSequence>();
            for(String line:text)lines.addAll(font.split(Component.literal(line),w-24));
            int pages=Math.max(1,(lines.size()+detailRows-1)/detailRows);detailPage=Math.clamp(detailPage,0,pages-1);
            int at=sy+60;
            for(int i=detailPage*detailRows;i<Math.min(lines.size(),(detailPage+1)*detailRows);i++){
                g.text(font,lines.get(i),x+12,at,i==0?HubTheme.TEXT:HubTheme.MUTED);at+=13;
            }
            String blocker=craftBlocker(id,row.itemId());
            if(!blocker.isEmpty()&&row.missing()>0)HubTheme.text(g,font,"暂不可合成："+blocker,x+12,y+h-(edit?68:44),w-24,HubTheme.WARN);
        }
        @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){detailPage=Math.max(0,detailPage-(int)Math.signum(vertical));return true;}
    });}
    private net.minecraft.client.gui.Font hostFont(){return shell.fontRenderer();}
    static void adjustments(HubShellScreen shell,String id,Runnable back){
        var p=BuildProjects.data().get(id);
        if(p!=null)shell.openModal(new BuildMaterialEditModal(id,null,p.materialRules(),back));
    }
    private void confirmOriginal(){shell.openModal(new ModalDialog(){
        public String title(){return "核对上次合成任务";}public int preferredWidth(){return 430;}public int preferredHeight(){return 220;}
        public void init(HubShellScreen host,int x,int y,int w,int h){
            host.button("取消",x+10,y+h-28,76,20,HubButton.Variant.GHOST,BuildMaterialsModal.this::back);
            var verify=host.button("查询并核对原任务",x+w-132,y+h-28,122,20,HubButton.Variant.PRIMARY,()->{try{BuildProjects.acknowledgeMaterial(id);error="";BuildMaterialsModal.this.back();}catch(Exception e){error=FlightClient.message(e);}});
            verify.active=FlightClient.instance().warehouse().loggedIn()&&!BuildProjects.materialBusy();
            verify.tooltip(FlightClient.instance().warehouse().loggedIn()?"重新查询本人任务与库存，不依赖旧检查缓存":"请先登录云仓，登录失败时无法核对原单");
        }
        public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
            int at=y+10;
            String body=FlightClient.instance().warehouse().loggedIn()?"将重新查询本人任务和云仓库存，确认原任务已经结束后解除本地等待。任务仍在运行或恢复时会继续等待；查询失败会保留原单。\n\n不会取消服务器任务，也不会重复合成。若库存仍有缺口，请核对后再下单。":"云仓尚未登录，当前无法查询原任务。请先恢复云仓登录，再回来核对；原单已保留，不会重复合成。";
            if(!error.isEmpty())body+="\n\n"+error;
            for(var line:hostFont().split(Component.literal(body),w-24)){if(at>y+h-40)break;g.text(hostFont(),line,x+12,at,HubTheme.TEXT);at+=13;}
        }
    });}
    @Override public void tick(){var check=BuildProjects.data().check(id);String next=(check.has("materialsQueriedAt")?check.get("materialsQueriedAt").getAsString():"")+BuildProjects.zonePolicy(id)+BuildProjects.reusableCheck(id)+querying()+BuildProjects.materialBusy()+BuildProjects.materialPending(id);if(!next.equals(revision)){revision=next;shell.rebuildPreservingFocus();}}
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        var list=materials();var check=BuildProjects.data().check(id);String status=querying()?BuildProjects.checking().status():BuildProjects.materialStatus(id);
        if(!querying()&&!BuildProjects.materialBusy()&&check.has("summary")&&(!check.has("materialsComplete")||!check.get("materialsComplete").getAsBoolean()))status=check.get("summary").getAsString();
        if(BuildProjects.metric(check,"unknown")>0||BuildProjects.metric(check,"unknownCost")>0)status="核算不完整：未加载 "+BuildProjects.metric(check,"unknown")+" 格，未知用料 "+BuildProjects.metric(check,"unknownCost")+" 格";
        if(BuildProjects.materialPending(id)&&BuildProjects.data().action(id).has("message"))status=BuildProjects.materialStatus(id);
        if(!querying()&&!BuildProjects.materialBusy()&&!BuildProjects.materialPending(id)&&!BuildCheckCache.matchesMaterialScope(check,BuildProjects.zonePolicy(id)))status="备料范围有变化，请刷新库存";
        if(!error.isEmpty())status=error;
        boolean scopeReady=BuildProjects.reusableCheck(id);
        HubTheme.panel(g,x+10,y+29,w-20,22,HubTheme.CARD_ALT,HubTheme.BORDER);
        var project=BuildProjects.data().get(id);
        String range=project!=null&&project.type()==BuildProjectData.Type.MAP_ART?"地图画 · 按施工条带核料":scopeSummary(id,w<440);
        HubTheme.text(g,hostFont(),"范围："+range,x+17,y+36,w-34,HubTheme.ACCENT_TEXT);
        HubTheme.text(g,hostFont(),status,x+12,y+57,w-24,error.isEmpty()?HubTheme.TEXT:HubTheme.WARN);
        boolean stockCurrent=scopeReady&&BuildCheckCache.stock(check,BuildProjects.scope(),FlightClient.instance().warehouse().owner(),BuildProjects.zonePolicy(id));
        long missing=list.stream().filter(r->r.missing()>0).count();HubTheme.text(g,hostFont(),(stockCurrent?"":"云仓待刷新 · ")+"共 "+list.size()+" 种 · 缺 "+missing+" 种 · "+(page+1)+" / "+Math.max(1,(list.size()+rows-1)/rows)+" 页",x+12,y+73,w-24,HubTheme.MUTED);
        for(int rowIndex=0;rowIndex<rows&&page*rows+rowIndex<list.size();rowIndex++){var row=list.get(page*rows+rowIndex);HubTheme.text(g,hostFont(),"还需 "+row.required()+" · 随身 "+row.carried()+" · 云仓 "+row.warehouse()+" · 仍缺 "+row.missing(),x+14,y+itemsY+22+rowIndex*34,w-28,row.missing()>0?HubTheme.WARN:HubTheme.MUTED);}
        if(list.isEmpty()&&!querying())HubTheme.text(g,hostFont(),scopeReady?"当前施工范围没有剩余材料需求。":"请按当前范围刷新库存。",x+12,y+itemsY+4,w-24,HubTheme.MUTED);
    }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){page=Math.max(0,page-(int)Math.signum(vertical));shell.rebuildPreservingFocus();return true;}
}
