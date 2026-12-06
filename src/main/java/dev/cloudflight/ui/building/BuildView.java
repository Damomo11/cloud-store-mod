package dev.cloudflight.ui.building;

import dev.cloudflight.*;
import dev.cloudflight.building.*;
import dev.cloudflight.compat.MinecraftCompat;
import dev.cloudflight.ui.shell.*;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Project overview: fixed controls, reusable observations and separately requested refreshes. */
public final class BuildView implements HubView {
    private HubShellScreen shell;
    private int left,top,w,h,page,rows,scroll,tab,checkTicks,visible,contentRows;
    private int dx,dw,bodyY,bodyH;
    private String selectedId="",message="",revision="";
    private boolean messageError;
    private List<BuildProjectData.Project> projects=List.of();
    private List<String> blockers=List.of();
    private record MaterialRow(String label,List<BuildMaterialPlan.Material> items){}
    private List<MaterialRow> materialGrid=List.of();
    private HubButton start,remove,projection,shelve,refresh,scan,craft,stop;
    private record Line(String text,int color){}
    private HubButton button(String label,int x,int y,int width,HubButton.Variant style,Runnable action){return shell.button(label,x,y,width,20,style,action);}
    private void failure(Exception error){message=FlightClient.message(error);messageError=true;}
    private void attempt(Runnable action){try{action.run();message="";messageError=false;shell.rebuildPreservingFocus();}catch(RuntimeException e){failure(e);}}
    private void selectTab(int value){tab=value;scroll=0;saveView();shell.rebuildPreservingFocus();}
    private void saveView(){var state=shell.state();state.buildingTab=tab;state.buildingScroll=scroll;state.buildingListPage=page;state.buildingViewedProject=selectedId;}
    private boolean querying(){var job=BuildProjects.checking();return job!=null&&!job.done()&&job.projectId().equals(selectedId);}
    private void refreshChecks(){
        try{blockers=BuildProjects.blockers();}catch(RuntimeException e){blockers=List.of(FlightClient.message(e));}
        if(start!=null){var next=BuildProjects.workflow();start.setMessage(Component.literal(next.label()));start.active=next.enabled();start.tooltip(next.hint());}
        if(remove!=null){String reason=BuildProjects.deleteBlocker(selectedId);remove.active=reason.isEmpty();remove.tooltip(reason.isEmpty()?"删除前再次确认；现场、源文件和日志保留":reason);}
        if(projection!=null){projection.setMessage(Component.literal(BuildProjects.projectionLoaded(selectedId)?"卸载投影":"载入投影"));projection.active=!GhastBuilder.active()&&!querying();projection.tooltip("非施工状态按需载入；检测只临时使用投影");}
        if(shelve!=null){var p=BuildProjects.selected();shelve.active=p!=null&&p.buildingState()!=BuildProjectData.BuildingState.COMPLETE&&p.buildingState()!=BuildProjectData.BuildingState.SHELVED&&!BuildProjects.materialBusy();shelve.tooltip(shelve.active?"保存进度并搁置，保留原任务；继续时先核对":"建筑已完成或已搁置；请使用上方对应控制");}
        if(refresh!=null)refresh.active=!querying()&&!BuildProjects.materialBusy();if(scan!=null){scan.active=!BuildProjects.materialBusy();scan.setMessage(Component.literal(querying()?"取消检测":"现场复核"));}
        if(craft!=null){var cloud=FlightClient.instance().warehouse();craft.active=!querying()&&!BuildProjects.materialBusy()&&!BuildProjects.materialPending(selectedId)&&cloud.loggedIn()&&!cloud.busy()&&BuildProjects.reusableCheck(selectedId)&&BuildCheckCache.stock(BuildProjects.data().check(selectedId),BuildProjects.selected().scope(),cloud.owner())&&materials().stream().anyMatch(r->r.missing()>0);}
        if(stop!=null)stop.active=BuildProjects.materialBusy();
    }
    private void resume(){try{
        var next=BuildProjects.workflow();if(!next.enabled())throw new IllegalStateException(next.hint());
        switch(next.action()){
            case CREATE -> shell.openModal(new BuildCreateModal());
            case CHECK -> {
                if(BuildProjects.selected().buildingState()==BuildProjectData.BuildingState.COMPLETE){BuildProjects.beginCheck();tab=2;saveView();shell.rebuildPreservingFocus();return;}
                if(!blockers.isEmpty()){tab=2;message=blockers.getFirst();messageError=true;saveView();shell.rebuildPreservingFocus();return;}
                var checked=BuildProjects.data().check(selectedId);boolean shortage=BuildProjects.reusableCheck(selectedId)&&BuildCheckCache.stock(checked,BuildProjects.selected().scope(),FlightClient.instance().warehouse().owner())&&materials().stream().anyMatch(r->r.missing()>0&&!r.craftable(FlightClient.instance().warehouse().owner()));
                if(shortage){tab=1;message="存在材料缺口，可查询合成或提醒补货；云仓变化后点击刷新材料";messageError=false;saveView();shell.rebuildPreservingFocus();return;}
                BuildProjects.prepareCheck();tab=2;saveView();shell.rebuildPreservingFocus();
            }
            case SHOW_CHECK -> selectTab(2);
            case MATERIALS -> selectTab(3);
            default -> BuildProjects.resumeSelected();
        }message="";messageError=false;
    }catch(Exception e){failure(e);refreshChecks();}}
    private void refreshMaterials(){try{BuildProjects.prepareCheck();message="材料更新在后台进行；保留当前页面与已有结果";messageError=false;refreshChecks();}catch(Exception e){failure(e);}}
    @Override public void init(HubShellScreen shell,int x,int y,int width,int height){
        this.shell=shell;left=x;top=y;w=width;h=height;start=remove=projection=shelve=refresh=scan=craft=stop=null;
        if(!BuildProjects.supported())return;
        var state=shell.state();projects=BuildProjects.list();var selected=BuildProjects.selected();selectedId=selected==null?"":selected.id();
        if(!selectedId.equals(state.buildingViewedProject)){state.buildingTab=state.buildingScroll=0;materialGrid=List.of();}tab=Math.clamp(state.buildingTab,0,3);scroll=state.buildingScroll;page=state.buildingListPage;
        if(!BuildProjects.warning().isEmpty()){message=BuildProjects.warning();messageError=true;}
        if(selected!=null)BuildProjects.requestHistory(selectedId);
        button("创建建筑",left+12,top+15,90,HubButton.Variant.SECONDARY,()->shell.openModal(new BuildCreateModal())).tooltip("选择已放置的投影并命名");
        start=button("开始建造",left+114,top+15,Math.max(40,Math.min(260,w-220)),HubButton.Variant.PRIMARY,this::resume);
        button("云端档案",left+w-94,top+15,82,HubButton.Variant.SECONDARY,()->shell.openModal(new BuildRecordsModal()));
        int listW=Math.min(220,Math.max(112,w/3));rows=Math.max(1,(h-93)/35);page=Math.clamp(page,0,Math.max(0,(projects.size()-1)/rows));
        for(int i=0;i<rows&&page*rows+i<projects.size();i++){var p=projects.get(page*rows+i);button(p.name(),left+12,top+56+i*35,listW-8,p.id().equals(selectedId)?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{try{BuildProjects.select(p.id());message="";messageError=false;shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}}).tooltip(p.buildingState().label()+" · "+p.status());}
        if(projects.size()>rows){int unit=(listW-20)/2;var previous=button("上一页",left+12,top+h-29,unit,HubButton.Variant.GHOST,()->{page--;saveView();shell.rebuildPreservingFocus();});previous.active=page>0;var next=button("下一页",left+18+unit,top+h-29,unit,HubButton.Variant.GHOST,()->{page++;saveView();shell.rebuildPreservingFocus();});next.active=(page+1)*rows<projects.size();}
        dx=left+listW+23;dw=w-listW-38;bodyY=top+102;bodyH=Math.max(24,h-(tab==0?184:157));
        if(selected==null){refreshChecks();saveView();return;}
        String[] names={"总览","材料","条件","任务"};int cell=(dw-12)/4;
        for(int i=0;i<4;i++){int value=i;button(names[i],dx+i*(cell+4),top+73,i==3?dw-3*(cell+4):cell,tab==i?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->selectTab(value)).tooltip("查看已有数据；不会重新查询");}
        int available=dw-7,unit=(available-12)/3;
        if(tab==1){
            refresh=button("刷新材料",dx,top+h-33,unit,HubButton.Variant.SECONDARY,this::refreshMaterials).tooltip("只查询建筑需要的物品数量，不计算配方或提交订单");
            button("材料明细",dx+unit+6,top+h-33,available-unit-6,HubButton.Variant.GHOST,()->shell.openModal(new BuildMaterialsModal(selectedId)));
        }
        if(tab==2){
            scan=button("现场复核",dx,top+h-33,unit,HubButton.Variant.SECONDARY,()->{try{if(querying()){BuildProjects.cancelCheck();message="检测已取消，未提交合成或取货";}else{BuildProjects.beginCheck();message="正在重新核算现场，原结果仍可查看";}messageError=false;refreshChecks();}catch(Exception e){failure(e);}}).tooltip("重新核算现场；进行中可取消，不会提交订单");
        }
        if(tab==0||tab==2||tab==3)button("详情日志",tab==0?dx:dx+unit+6,top+h-(tab==0?60:33),tab==0?available:available-unit-6,HubButton.Variant.GHOST,()->shell.openModal(new BuildInfoModal(selectedId,BuildInfoModal.Mode.DETAILS)));
        if(tab==0){
            projection=button("载入投影",dx,top+h-33,unit,HubButton.Variant.SECONDARY,()->{try{BuildProjects.toggleProjection(selectedId);refreshChecks();}catch(Exception e){failure(e);}});
            shelve=button("搁置建筑",dx+unit+6,top+h-33,unit,HubButton.Variant.SECONDARY,()->{try{BuildProjects.shelve(selectedId);message="建筑已搁置，进度与原任务已保留";messageError=false;shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}});
            remove=button("删除建筑",dx+2*(unit+6),top+h-33,available-2*(unit+6),HubButton.Variant.DANGER,()->confirmDelete(shell,selected));
        }
        if(tab==1)initMaterials();if(tab==3)initTasks();refreshChecks();saveView();
    }
    private List<BuildMaterialPlan.Material> materials(){try{return BuildProjects.materialRows(selectedId);}catch(RuntimeException e){failure(e);return List.of();}}
    private List<BuildMaterialPlan.Material> table(){var list=new ArrayList<>(materials());list.sort(Comparator.comparing((BuildMaterialPlan.Material r)->r.missing()==0).thenComparing(BuildMaterialPlan.Material::name).thenComparing(BuildMaterialPlan.Material::itemId));if(shell.state().buildingOnlyMissing)list.removeIf(r->r.missing()==0);return list;}
    private void initMaterials(){
        int unit=(dw-8)/2;
        craft=button("合成缺料",dx,bodyY,unit,HubButton.Variant.PRIMARY,()->{try{BuildProjects.craftMaterials(selectedId,"");selectTab(3);}catch(Exception e){failure(e);}}).tooltip("点击后才查询配方并逐项合成；不会取货");
        button(shell.state().buildingOnlyMissing?"只看缺料":"全部材料",dx+unit+8,bodyY,dw-unit-8,HubButton.Variant.SECONDARY,()->{shell.state().buildingOnlyMissing=!shell.state().buildingOnlyMissing;scroll=0;saveView();shell.rebuildPreservingFocus();});
        var list=table();int columns=Math.max(1,dw/48),tile=Math.min(44,(dw-(columns-1)*4)/columns);var grid=new ArrayList<MaterialRow>();
        for(boolean missing:new boolean[]{true,false}){
            var group=list.stream().filter(row->(row.missing()>0)==missing).toList();
            for(int at=0;at<group.size();at+=columns)grid.add(new MaterialRow((missing?"缺少材料":"足够材料")+" · "+group.size()+" 种",group.subList(at,Math.min(group.size(),at+columns))));
        }
        materialGrid=List.copyOf(grid);visible=Math.max(1,(bodyH-26)/62);contentRows=grid.size();scroll=Math.clamp(scroll,0,Math.max(0,contentRows-visible));
        for(int i=0;i<visible&&i+scroll<grid.size();i++){
            var line=grid.get(i+scroll);
            for(int col=0;col<line.items().size();col++){
                var row=line.items().get(col);long number=row.missing()>0?row.missing():row.required();
                shell.button(materialName(row),dx+col*(tile+4),bodyY+44+i*62,tile,44,row.missing()>0?HubButton.Variant.DANGER:HubButton.Variant.SECONDARY,()->BuildMaterialsModal.inspect(shell,selectedId,row.itemId()))
                    .materialTile(row.itemId(),number).tooltip(materialName(row)+"\n"+row.itemId()+"\n需要 "+row.required()+" · 随身 "+row.carried()+" · 云仓可供 "+row.warehouse()+"\n"+(row.missing()>0?"缺少 "+row.missing()+"（格内数字）":"材料足够 · 格内数字为需求数量")+"\n点击查看明细、合成或补货提醒");
            }
        }
    }
    private static String materialName(BuildMaterialPlan.Material row){if(!row.name().equals(row.itemId()))return row.name();try{return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(row.itemId())).getDefaultInstance().getHoverName().getString();}catch(RuntimeException e){return row.itemId();}}
    private void initTasks(){int unit=(dw-8)/2;stop=button("停止后续",dx,bodyY,unit,HubButton.Variant.SECONDARY,()->attempt(BuildProjects::stopMaterialWork));var check=button("核对结果",dx+unit+8,bodyY,dw-unit-8,HubButton.Variant.SECONDARY,()->BuildMaterialsModal.confirmOriginal(shell,selectedId));check.active=BuildProjects.materialPending(selectedId)&&!BuildProjects.materialBusy();check.tooltip("刷新材料后确认原任务已结束；不会重复下单");}
    @Override public void tick(){
        if(!BuildProjects.supported())return;if(GhastBuilder.active()){MinecraftCompat.setScreen(Minecraft.getInstance(),null);return;}
        if(++checkTicks%5!=0)return;refreshChecks();var check=BuildProjects.data().check(selectedId);String key=selectedId+tab+querying()+BuildProjects.materialBusy()+BuildProjects.materialPending(selectedId)+check.toString().hashCode();if(tab==1)key+=table().stream().map(r->r.itemId()+":"+r.missing()+":"+r.carried()+":"+r.warehouse()).toList();if(!key.equals(revision)){revision=key;shell.rebuildPreservingFocus();}
    }
    private List<Line> overview(BuildProjectData.Project p){
        var result=new ArrayList<Line>();var check=BuildProjects.data().check(p.id());var metrics=BuildProjects.data().metrics(p.id());
        long remaining=p.journals().isEmpty()?BuildProjects.metric(check,"remaining"):p.remaining();result.add(new Line("进度 · "+(check.has("remaining")||!p.journals().isEmpty()?"剩余 "+remaining+" 格":"尚未核算"),HubTheme.TEXT));result.add(new Line("累计施工 · "+BuildProjectHistory.duration(BuildProjects.metric(metrics,"activeMillis")),HubTheme.TEXT));
        var list=materials();long missing=list.stream().filter(r->r.missing()>0).count(),craftable=list.stream().filter(r->r.craftable(FlightClient.instance().warehouse().owner())).count();result.add(new Line("材料 · "+list.size()+" 类 · 缺 "+missing+" 类 · 可合成 "+craftable+" 类",missing>0?HubTheme.WARN:HubTheme.SUCCESS));
        for(var row:list)if(row.missing()>0&&!row.craftable(FlightClient.instance().warehouse().owner())){result.add(new Line("需补货 · "+materialName(row)+" ×"+row.missing(),HubTheme.DANGER));break;}
        result.add(new Line("当前步骤 · "+(querying()?BuildProjects.checking().status():BuildProjects.materialBusy()||BuildProjects.materialPending(p.id())?BuildProjects.materialStatus(p.id()):BuildProjects.workflow().hint()),HubTheme.TEXT));
        if(!blockers.isEmpty())result.add(new Line("待处理 · "+blockers.getFirst(),HubTheme.DANGER));
        result.add(new Line("材料快照 · "+time(check,"materialsQueriedAt"),HubTheme.MUTED));result.add(new Line("现场核算 · "+time(check,check.has("scanAt")?"scanAt":"at"),HubTheme.MUTED));
        if(check.has("materialsComplete")&&(!BuildCheckCache.stock(check,p.scope(),FlightClient.instance().warehouse().owner())||!BuildProjects.reusableCheck(p.id())))result.add(new Line("材料需刷新 · 当前保留上次结果",HubTheme.WARN));
        return result;
    }
    private static String time(com.google.gson.JsonObject value,String key){String text=HubCloudApi.text(value,key,"");if(text.isEmpty())return "尚无结果";try{return java.time.Instant.parse(text).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"));}catch(RuntimeException e){return text;}}
    private List<Line> tasks(BuildProjectData.Project p){var result=new ArrayList<Line>();result.add(new Line("合成任务 · "+BuildProjects.materialStatus(p.id()),HubTheme.TEXT));var action=BuildProjects.data().action(p.id());for(String key:List.of("itemId","message","receiptAt","outcome"))if(action.has(key))result.add(new Line(action.get(key).getAsString(),HubTheme.MUTED));if(p.unresolvedOrder())result.add(new Line("取货原单待核对；继续建造时先核对实收，不会重发",HubTheme.WARN));var interruption=BuildProjects.data().interruption(p.id());if(interruption!=null){result.add(new Line("上次中断 · "+interruption.reason(),HubTheme.DANGER));result.add(new Line("处理建议 · "+interruption.advice().next(),HubTheme.TEXT));}result.add(new Line("机器人消息与物品实收分别核对；详细记录见详情日志",HubTheme.MUTED));return result;}
    private void renderLines(GuiGraphicsExtractor g,List<Line> source,int y,int height){var font=shell.fontRenderer();var text=new ArrayList<net.minecraft.util.FormattedCharSequence>();var colors=new ArrayList<Integer>();for(var line:source)for(var part:font.split(Component.literal(line.text()),Math.max(30,dw))){text.add(part);colors.add(line.color());}visible=Math.max(1,height/13);contentRows=text.size();scroll=Math.clamp(scroll,0,Math.max(0,contentRows-visible));for(int i=0;i<visible&&i+scroll<text.size();i++)g.text(font,text.get(i+scroll),dx,y+i*13,colors.get(i+scroll));}
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float delta,int x,int y,int width,int height){
        var font=shell.fontRenderer();if(!BuildProjects.supported()){int at=top+22;for(var line:font.split(Component.literal(dev.cloudflight.compat.PrinterCapabilities.unavailableReason()),w-30)){g.text(font,line,left+15,at,HubTheme.WARN);at+=13;}return;}
        int listW=Math.min(220,Math.max(112,w/3));g.fill(left+listW+10,top+48,left+listW+11,top+h-11,HubTheme.BORDER);
        for(int i=0;i<rows&&page*rows+i<projects.size();i++){var p=projects.get(page*rows+i);int color=switch(p.buildingState()){case BUILDING->HubTheme.ACCENT;case COMPLETE->HubTheme.SUCCESS;case SHELVED->HubTheme.WARN;default->HubTheme.MUTED;};HubTheme.text(g,font,p.buildingState().label(),left+15,top+79+i*35,listW-14,color);}
        var p=BuildProjects.selected();if(p==null){renderLines(g,List.of(new Line("先选择已放置的投影并创建建筑。",HubTheme.TEXT),new Line("每个建筑分别保存材料、进度、条件和任务；查看页面直接使用已有结果。",HubTheme.MUTED)),top+58,h-80);return;}
        HubTheme.text(g,font,p.name()+" · "+p.buildingState().label(),dx,top+52,dw,HubTheme.TEXT);
        if(!message.isEmpty())HubTheme.text(g,font,message,dx,top+h-(tab==0?77:50),dw,messageError?HubTheme.DANGER:HubTheme.MUTED);
        switch(tab){
            case 0 -> {
                var checked=BuildProjects.data().check(p.id());long total=BuildProjects.metric(checked,"totalTargets"),remaining=p.journals().isEmpty()?BuildProjects.metric(checked,"remaining"):p.remaining();var stock=materials();long need=stock.stream().mapToLong(BuildMaterialPlan.Material::required).sum(),missing=stock.stream().mapToLong(BuildMaterialPlan.Material::missing).sum();double built=total>0?Math.clamp((double)(total-remaining)/total,0,1):0,supplied=need>0?Math.clamp((double)(need-missing)/need,0,1):0;int half=(dw-10)/2;
                HubTheme.text(g,font,"建造 "+Math.round(built*100)+"%",dx,bodyY,half,HubTheme.TEXT);HubTheme.progressBar(g,dx,bodyY+13,half,5,built,HubTheme.ACCENT);HubTheme.text(g,font,"供料 "+Math.round(supplied*100)+"%",dx+half+10,bodyY,dw-half-10,HubTheme.TEXT);HubTheme.progressBar(g,dx+half+10,bodyY+13,dw-half-10,5,supplied,HubTheme.SUCCESS);renderLines(g,overview(p),bodyY+26,bodyH-26);
            }
            case 1 -> {for(int i=0;i<visible&&i+scroll<materialGrid.size();i++){var row=materialGrid.get(i+scroll);boolean missing=row.items().getFirst().missing()>0;HubTheme.text(g,font,row.label(),dx,bodyY+30+i*62,dw,missing?HubTheme.DANGER:HubTheme.SUCCESS);}if(materialGrid.isEmpty())HubTheme.text(g,font,querying()?"正在更新材料，已有结果保留":shell.state().buildingOnlyMissing?"当前没有缺少的材料":"暂无材料结果；点击刷新材料进行首次核算",dx,bodyY+35,dw,HubTheme.MUTED);}

            case 2 -> {var list=BuildInfoModal.checklist(BuildProjects.checkRows(p.id()),BuildProjects.data().check(p.id()).has("summary"),blockers);visible=Math.max(1,bodyH/36);contentRows=list.size();scroll=Math.clamp(scroll,0,Math.max(0,contentRows-visible));for(int i=0;i<visible&&i+scroll<list.size();i++){var row=list.get(i+scroll);int at=bodyY+i*36,color=row.state().equals("通过")?HubTheme.SUCCESS:row.state().equals("未通过")?HubTheme.DANGER:HubTheme.WARN;HubTheme.panel(g,dx,at,dw,32,HubTheme.CARD,HubTheme.BORDER);BuildInfoModal.checkIcon(g,dx+6,at+5,row.state(),color);HubTheme.text(g,font,row.name()+" · "+row.state(),dx+22,at+4,dw-26,color);HubTheme.text(g,font,row.detail(),dx+6,at+18,dw-12,HubTheme.TEXT);}}
            case 3 -> renderLines(g,tasks(p),bodyY+29,bodyH-29);
        }
        if(contentRows>visible&&message.isEmpty())HubTheme.text(g,font,"滚轮查看 · "+Math.min(contentRows,scroll+1)+" / "+contentRows,dx,top+h-(tab==0?77:50),dw,HubTheme.MUTED);
    }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){if(mx<dx||my<bodyY||my>bodyY+bodyH)return false;scroll=Math.clamp(scroll-(int)Math.signum(vertical)*2,0,Math.max(0,contentRows-visible));saveView();if(tab==1)shell.rebuildPreservingFocus();return true;}
    @Override public boolean keyPressed(KeyEvent event){if(BuildProjects.supported()&&BuildInput.resumeKey()!=null&&BuildInput.resumeKey().matches(event)){resume();return true;}return false;}
    @Override public String statusText(){return !message.isEmpty()?message:querying()?BuildProjects.checking().status():"查看不会重新查询 · 刷新材料复用现场 · 现场复核重新核算 · Esc 暂停";}
    @Override public boolean statusError(){return !message.isEmpty()&&messageError;}
    @Override public void removed(){if(shell!=null)saveView();}
    public static void confirmDelete(HubShellScreen shell,BuildProjectData.Project project){shell.openModal(new ModalDialog(){
        private String error="";
        public String title(){return "删除建筑工程";}public int preferredWidth(){return 380;}public int preferredHeight(){return 190;}
        public void init(HubShellScreen host,int x,int y,int width,int height){
            int half=(width-30)/2;host.button("取消",x+10,y+height-28,half,20,HubButton.Variant.GHOST,host::closeModal);
            host.button("删除工程",x+20+half,y+height-28,half,20,HubButton.Variant.DANGER,()->{try{BuildProjects.delete(project.id());host.closeModal();host.showMessage("工程已移出列表，建筑和历史日志已保留",false);}catch(Exception e){error=FlightClient.message(e);}});
        }
        public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int width,int height){int at=y+8;String text="删除“"+project.name()+"”？\n仅移出工程列表，保留现场建筑、投影源文件、历史施工日志与工程归档。\n"+error;for(var line:Minecraft.getInstance().font.split(Component.literal(text),width-24)){if(at>y+height-43)break;g.text(Minecraft.getInstance().font,line,x+12,at,error.isEmpty()?HubTheme.TEXT:HubTheme.WARN);at+=13;}}
    });}
}
