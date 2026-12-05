package dev.cloudflight.ui.building;

import dev.cloudflight.FlightClient;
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

/** Project dashboard: select placement in creation, check, start, inspect or remove a saved building. */
public final class BuildView implements HubView {
    private HubShellScreen shell;
    private int left,top,w,h,page,rows,scroll,lineCount,checkTicks;
    private String message="",selectedId="";
    private boolean messageError;
    private List<BuildProjectData.Project> projects=List.of();
    private List<String> blockers=List.of();
    private HubButton start,remove,projection,shelve;
    private HubButton button(String label,int x,int y,int width,HubButton.Variant style,Runnable action){return shell.button(label,x,y,width,20,style,action);}
    private void failure(Exception error){message=FlightClient.message(error);messageError=true;scroll=0;}
    private void refresh(){
        if(!BuildProjects.supported()){projects=List.of();return;}
        projects=BuildProjects.list();var p=BuildProjects.selected();String id=p==null?"":p.id();if(!id.equals(selectedId))scroll=0;selectedId=id;
        if(!BuildProjects.warning().isEmpty()){message=BuildProjects.warning();messageError=true;}
        if(p!=null)BuildProjects.requestHistory(p.id());updateChecks();
    }
    private void updateChecks(){
        try{blockers=BuildProjects.blockers();}catch(RuntimeException e){blockers=List.of(FlightClient.message(e));}
        if(start!=null){var next=BuildProjects.workflow();start.setMessage(Component.literal(next.label()));start.active=next.enabled();start.tooltip(next.hint());}
        if(remove!=null){String reason=BuildProjects.deleteBlocker(selectedId);remove.active=reason.isEmpty();remove.tooltip(reason.isEmpty()?"移除当前建筑工程；再次确认后删除，现场建筑、源文件和日志保留":reason);}
        if(projection!=null){boolean loaded=BuildProjects.projectionLoaded(selectedId);projection.setMessage(Component.literal(loaded?"卸载投影":"载入投影"));var job=BuildProjects.checking();projection.active=!GhastBuilder.active()&&(job==null||job.done());projection.tooltip(projection.active?"仅操作当前工程投影；未开始、完成和搁置时按需载入，开工时自动恢复":"请先暂停施工，或在检测页完成／取消当前检测");}
        if(shelve!=null){var p=BuildProjects.selected();String reason=p==null?"请先选择建筑":p.buildingState()==BuildProjectData.BuildingState.COMPLETE?"建筑已完成，无需搁置":p.buildingState()==BuildProjectData.BuildingState.SHELVED?"建筑已搁置；点击顶部继续建造":GhastBuilder.active()?"请先按 Esc 暂停施工":BuildProjects.materialBusy()?"请先停止并核对当前合成任务":"";shelve.active=reason.isEmpty();shelve.tooltip(reason.isEmpty()?"搁置并卸载投影，保留进度、材料、原订单和日志；继续时重新检测":reason);}
    }
    private void resume(){try{
        var next=BuildProjects.workflow();if(!next.enabled())throw new IllegalStateException(next.hint());
        switch(next.action()){
            case CREATE -> shell.openModal(new BuildCreateModal());
            case CHECK -> {BuildProjects.beginCheck();shell.openModal(new BuildInfoModal(selectedId,BuildInfoModal.Mode.CHECK));}
            case SHOW_CHECK -> shell.openModal(new BuildInfoModal(selectedId,BuildInfoModal.Mode.CHECK));
            case MATERIALS -> shell.openModal(new BuildMaterialsModal(selectedId));
            default -> BuildProjects.resumeSelected();
        }
        message="";messageError=false;
    }catch(Exception e){failure(e);updateChecks();}}

    @Override public void init(HubShellScreen shell,int x,int y,int width,int height){
        this.shell=shell;left=x;top=y;w=width;h=height;start=remove=projection=shelve=null;refresh();if(!BuildProjects.supported())return;
        button("创建建筑",left+12,top+15,90,HubButton.Variant.SECONDARY,()->shell.openModal(new BuildCreateModal())).tooltip("从当前已放置的投影中选择一个，再到下一页命名");
        start=button("开始建造",left+114,top+15,Math.max(40,Math.min(260,w-220)),HubButton.Variant.PRIMARY,this::resume);updateChecks();
        button("云端档案",left+w-94,top+15,82,HubButton.Variant.SECONDARY,()->shell.openModal(new BuildRecordsModal())).tooltip("每日贡献、累计施工、建筑纪念与完整云端档案导出");
        int listW=Math.min(220,Math.max(120,w/3));rows=Math.max(1,(h-93)/35);page=Math.clamp(page,0,Math.max(0,(projects.size()-1)/rows));
        for(int i=0;i<rows&&page*rows+i<projects.size();i++){
            var p=projects.get(page*rows+i);button(p.name(),left+12,top+56+i*35,listW-8,p.id().equals(selectedId)?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.select(p.id());message="";messageError=false;shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}
            }).tooltip(p.buildingState().label()+" · "+p.status()+(p.unresolvedOrder()?"\n原取货单待核对":""));
        }
        if(projects.size()>rows){int pager=(listW-20)/2;var previous=button("上一页",left+12,top+h-29,pager,HubButton.Variant.GHOST,()->{page--;shell.rebuildPreservingFocus();});previous.active=page>0;var next=button("下一页",left+18+pager,top+h-29,pager,HubButton.Variant.GHOST,()->{page++;shell.rebuildPreservingFocus();});next.active=(page+1)*rows<projects.size();}
        var p=BuildProjects.selected();if(p==null)return;
        int dx=left+listW+23,available=w-listW-45,unit=(available-12)/3;
        button("检测清单",dx,top+h-60,unit,HubButton.Variant.SECONDARY,()->{
            try{var job=BuildProjects.checking();if(job==null||job.done())BuildProjects.beginCheck();shell.openModal(new BuildInfoModal(p.id(),BuildInfoModal.Mode.CHECK));}catch(Exception e){failure(e);}
        }).tooltip("只读检测，不取货、不合成、不放方块；结果显示下一步");
        button("原料与合成",dx+unit+6,top+h-60,unit,HubButton.Variant.SECONDARY,()->{
            try{if(BuildProjects.materialRows(p.id()).isEmpty()&&!BuildProjects.materialBusy()&&(BuildProjects.checking()==null||BuildProjects.checking().done()))BuildProjects.beginCheck();shell.openModal(new BuildMaterialsModal(p.id()));}catch(Exception e){failure(e);}
        });
        button("详情与日志",dx+2*(unit+6),top+h-60,available-2*(unit+6),HubButton.Variant.GHOST,()->shell.openModal(new BuildInfoModal(p.id(),BuildInfoModal.Mode.DETAILS))).tooltip("施工统计、分环节耗时、异常日志与导出");
        projection=button("载入投影",dx,top+h-33,unit,HubButton.Variant.SECONDARY,()->{try{BuildProjects.toggleProjection(p.id());message="";messageError=false;updateChecks();}catch(Exception e){failure(e);}});
        shelve=button("搁置建筑",dx+unit+6,top+h-33,unit,HubButton.Variant.SECONDARY,()->{try{BuildProjects.shelve(p.id());message="建筑已搁置，继续时点击顶部继续建造";messageError=false;shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}});
        remove=button("删除建筑",dx+2*(unit+6),top+h-33,available-2*(unit+6),HubButton.Variant.DANGER,()->confirmDelete(shell,p));updateChecks();
    }

    public static void confirmDelete(HubShellScreen shell,BuildProjectData.Project project){shell.openModal(new ModalDialog(){
        private String error="";
        public String title(){return "删除建筑工程";}public int preferredWidth(){return 380;}public int preferredHeight(){return 190;}
        public void init(HubShellScreen host,int x,int y,int width,int height){
            int half=(width-30)/2;host.button("取消",x+10,y+height-28,half,20,HubButton.Variant.GHOST,host::closeModal);
            host.button("删除工程",x+20+half,y+height-28,half,20,HubButton.Variant.DANGER,()->{try{BuildProjects.delete(project.id());host.closeModal();host.showMessage("工程已移出列表，建筑和历史日志已保留",false);}catch(Exception e){error=FlightClient.message(e);}});
        }
        public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int width,int height){int at=y+8;String text="删除“"+project.name()+"”？\n仅移出工程列表，保留现场建筑、投影源文件、历史施工日志与工程归档。\n"+error;for(var line:Minecraft.getInstance().font.split(Component.literal(text),width-24)){if(at>y+height-43)break;g.text(Minecraft.getInstance().font,line,x+12,at,error.isEmpty()?HubTheme.TEXT:HubTheme.WARN);at+=13;}}
    });}
    @Override public void tick(){if(!BuildProjects.supported())return;if(GhastBuilder.active()){MinecraftCompat.setScreen(Minecraft.getInstance(),null);return;}if(++checkTicks%10==0)updateChecks();}
    private int visibleLines(){return Math.max(1,(h-127)/13);}
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float delta,int x,int y,int width,int height){
        var font=shell.fontRenderer();if(!BuildProjects.supported()){int at=top+22;for(var line:font.split(Component.literal(dev.cloudflight.compat.PrinterCapabilities.unavailableReason()),w-30)){g.text(font,line,left+15,at,HubTheme.WARN);at+=13;}return;}
        int listW=Math.min(220,Math.max(120,w/3)),dx=left+listW+23,dw=w-listW-38;g.fill(left+listW+10,top+48,left+listW+11,top+h-11,HubTheme.BORDER);
        for(int i=0;i<rows&&page*rows+i<projects.size();i++){var p=projects.get(page*rows+i);int color=switch(p.buildingState()){case BUILDING->HubTheme.ACCENT;case COMPLETE->HubTheme.SUCCESS;case SHELVED->HubTheme.WARN;default->HubTheme.MUTED;};HubTheme.text(g,font,p.buildingState().label(),left+15,top+79+i*35,listW-14,color);}
        var lines=new ArrayList<String>();var p=BuildProjects.selected();if(!message.isEmpty())lines.add((messageError?"操作未完成 · ":"")+message);
        if(p==null){lines.add("点击顶部“开始建造 · 选投影”，选择投影并命名。");lines.add("创建后进入逐项检测清单，通过后再确认开工。");lines.add("工程保存投影绑定，开工时自动恢复显示与位置。");}
        else{
            var stats=BuildProjects.data().metrics(p.id());lines.add(p.name());lines.add("状态 · "+p.buildingState().label());lines.add("下一步 · "+BuildProjects.workflow().hint());lines.add("累计施工时间 · "+(stats.isEmpty()?"正在汇总…":BuildProjectHistory.duration(BuildProjects.metric(stats,"activeMillis"))));lines.add("施工详情 · "+p.status());
            lines.add(FlightClient.instance().records().status());
            var stop=BuildProjects.data().interruption(p.id());if(stop!=null){lines.add("中断 · "+BuildFeedback.phaseName(stop.phase())+" · "+stop.reason());lines.add("下一步 · "+stop.advice().next());}
            lines.add("绑定投影 · "+p.placement().get("name"));lines.add("位置 · "+p.dimension()+" "+p.placement().get("origin"));
            boolean unknown=p.phase().equals("ready")||p.phase().equals("shelved")&&BuildProjects.data().firstStart(p.id())||p.phase().equals("scan")||p.phase().equals("paused")&&stop!=null&&Set.of("start","scan").contains(stop.phase());
            lines.add("施工层 · "+(unknown?"待核算":"Y"+p.layer())+" · 待建 "+(unknown?"待核算":p.remaining()+" 格"));
            var check=BuildProjects.data().check(p.id());if(check.has("summary"))lines.add("上次检测 · "+check.get("summary").getAsString());
            if(p.unresolvedOrder())lines.add("原取货单待核对，请回原乐魂背顶继续。");
            for(String blocker:blockers)lines.add("待处理 · "+blocker);
            lines.add("首次开工预留27个空格；恢复时已有本工程建材也计入。");lines.add("Esc 暂停 · "+BuildInput.resumeLabel()+" 恢复所选建筑");
        }
        var wrapped=new ArrayList<net.minecraft.util.FormattedCharSequence>();for(String line:lines)wrapped.addAll(font.split(Component.literal(line),Math.max(30,dw)));lineCount=wrapped.size();scroll=Math.clamp(scroll,0,Math.max(0,lineCount-visibleLines()));int at=top+58;
        for(int i=scroll;i<Math.min(lineCount,scroll+visibleLines());i++){g.text(font,wrapped.get(i),dx,at,HubTheme.TEXT);at+=13;}
        if(lineCount>visibleLines())HubTheme.text(g,font,"滚轮查看 · "+(scroll+1)+"/"+lineCount,dx,top+h-78,dw,HubTheme.MUTED);
    }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){int listW=Math.min(220,Math.max(120,w/3));if(mx<left+listW+12||my<top+48||my>top+h-72||lineCount<=visibleLines())return false;scroll=Math.clamp(scroll-(int)Math.signum(vertical)*3,0,Math.max(0,lineCount-visibleLines()));return true;}
    @Override public boolean keyPressed(KeyEvent event){if(BuildProjects.supported()&&BuildInput.resumeKey()!=null&&BuildInput.resumeKey().matches(event)){resume();return true;}return false;}
    @Override public String statusText(){if(!message.isEmpty())return message;if(!blockers.isEmpty())return blockers.getFirst();return "创建建筑 → 检测条件 → 处理缺料 → 开始；Esc 暂停，详情中保留完整日志";}
    @Override public boolean statusError(){return !message.isEmpty()?messageError:!blockers.isEmpty();}
}
