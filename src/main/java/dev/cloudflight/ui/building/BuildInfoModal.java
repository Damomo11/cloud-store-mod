package dev.cloudflight.ui.building;

import com.google.gson.*;
import dev.cloudflight.FlightClient;
import dev.cloudflight.building.*;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Project-scoped details, checks and recent incidents; full raw events remain exportable. */
public final class BuildInfoModal implements ModalDialog {
    public enum Mode {DETAILS,CHECK,LOG}
    private final String id;
    private Mode mode;
    private int page,rows=1;
    private boolean errorsOnly;
    private String error="";
    private HubShellScreen shell;
    private String revision="";
    public BuildInfoModal(String id,Mode mode){this.id=id;this.mode=mode;BuildProjects.requestHistory(id,true);}
    @Override public String title(){var p=BuildProjects.data().get(id);return (p==null?"建筑":p.name())+" · 工程信息";}
    @Override public int preferredWidth(){return 560;}
    @Override public int preferredHeight(){return 400;}
    @Override public void init(HubShellScreen shell,int x,int y,int w,int h){
        this.shell=shell;String[] names={"详细信息","开工检测","建筑日志"};int tab=(w-32)/3;
        for(int i=0;i<3;i++){Mode next=Mode.values()[i];shell.button(names[i],x+10+i*(tab+6),y+4,tab,20,mode==next?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{mode=next;page=0;error="";if(next==Mode.LOG)BuildProjects.requestHistory(id,true);shell.rebuildPreservingFocus();});}
        shell.button(mode==Mode.LOG?"复制日志":"复制诊断",x+10,y+30,84,20,HubButton.Variant.SECONDARY,()->{
            try{shell.setClipboard(mode==Mode.LOG?new GsonBuilder().setPrettyPrinting().create().toJson(BuildProjects.recent(id)):BuildProjects.diagnostics());shell.showMessage("已复制当前建筑的排查信息",false);}catch(Exception e){error=FlightClient.message(e);}
        });
        if(mode==Mode.LOG)shell.button(errorsOnly?"仅异常：开":"仅异常：关",x+100,y+30,76,20,HubButton.Variant.GHOST,()->{errorsOnly=!errorsOnly;page=0;shell.rebuildPreservingFocus();});
        else shell.button("原料查询",x+100,y+30,76,20,HubButton.Variant.SECONDARY,()->{try{if(!BuildProjects.materialBusy()&&(BuildProjects.checking()==null||BuildProjects.checking().done()))BuildProjects.beginCheck();shell.openModal(new BuildMaterialsModal(id));}catch(Exception e){error=FlightClient.message(e);}});
        shell.button("日志目录",x+w-82,y+30,72,20,HubButton.Variant.GHOST,()->{try{BuildProjects.openLogDirectory();}catch(Exception e){error=FlightClient.message(e);}});
        shell.button(mode==Mode.CHECK&&BuildProjects.checking()!=null&&!BuildProjects.checking().done()?"取消检测":mode==Mode.CHECK?"重新检测":"导出日志包",x+10,y+h-28,88,20,HubButton.Variant.SECONDARY,()->{
            try{if(mode==Mode.CHECK){if(BuildProjects.checking()!=null&&!BuildProjects.checking().done())BuildProjects.cancelCheck();else BuildProjects.beginCheck();shell.rebuildPreservingFocus();}else BuildProjects.exportSelected();error="";page=0;}catch(Exception e){error=FlightClient.message(e);}
        });
        if(mode==Mode.CHECK){
            var next=BuildProjects.workflow();
            var proceed=shell.button(next.label(),x+104,y+h-28,94,20,HubButton.Variant.PRIMARY,()->{
                try{if(BuildProjects.workflow().action()==BuildWorkflow.Action.MATERIALS)shell.openModal(new BuildMaterialsModal(id));else BuildProjects.resumeSelected();}catch(Exception e){error=FlightClient.message(e);}
            });
            proceed.active=next.enabled()&&Set.of(BuildWorkflow.Action.START,BuildWorkflow.Action.RESUME,BuildWorkflow.Action.RECONCILE,BuildWorkflow.Action.REPAIR,BuildWorkflow.Action.MATERIALS).contains(next.action());proceed.tooltip(next.hint());
        }else if(mode==Mode.DETAILS){
            var remove=shell.button("删除工程",x+104,y+h-28,76,20,HubButton.Variant.DANGER,()->{var p=BuildProjects.data().get(id);if(p!=null)BuildView.confirmDelete(shell,p);});
            var p=BuildProjects.data().get(id);remove.active=p!=null&&!p.unresolvedOrder()&&!BuildProjects.materialPending(id)&&!BuildProjects.materialBusy();remove.tooltip("删除前再次确认；已建建筑与历史档案保留");
        }
        rows=Math.max(1,(h-98)/12);
        shell.button("上一页",x+w-110,y+h-28,46,20,HubButton.Variant.GHOST,()->page=Math.max(0,page-1));
        shell.button("下一页",x+w-58,y+h-28,46,20,HubButton.Variant.GHOST,()->page++);
    }
    @Override public void tick(){var job=BuildProjects.checking();var flow=BuildProjects.workflow();String next=(job==null?"":job.projectId()+job.done())+BuildProjects.materialBusy()+BuildProjects.materialPending(id)+flow.label()+flow.hint()+flow.enabled();if(!next.equals(revision)){revision=next;shell.rebuildPreservingFocus();}}
    private List<String> lines(){
        if(mode==Mode.DETAILS)return BuildProjects.details(id);
        if(mode==Mode.CHECK){
            var list=new ArrayList<String>();var job=BuildProjects.checking();
            if(job!=null && job.projectId().equals(id)){
                list.add(job.status());for(var row:job.rows())list.add("["+row.state()+"] "+row.name()+" · "+row.detail());
            }else{
                var saved=BuildProjects.data().check(id);
                if(saved.has("summary")){list.add("上次检测 · "+saved.get("summary").getAsString());list.add("检测时间 · "+saved.get("at").getAsString());if(saved.has("rows"))for(var item:saved.getAsJsonArray("rows")){var r=item.getAsJsonObject();list.add("["+r.get("state").getAsString()+"] "+r.get("name").getAsString()+" · "+r.get("detail").getAsString());}}
                else list.add("点击重新检测，核对当前投影、坐骑、装备、背包和云仓材料。");
            }
            list.add("下一步 · "+BuildProjects.workflow().hint());list.add("关闭页面检测会继续；需要停止请点击取消检测。");list.add("检测只查询状态和库存，不取货、不合成、不放方块。");return list;
        }
        var list=new ArrayList<String>();list.add("只显示当前建筑的最近记录；日志包包含完整历次施工事件。");list.add(BuildProjects.historyStatus(id));
        for(var event:BuildProjects.recent(id)){
            String type=event.has("type")?event.get("type").getAsString():"event";
            boolean bad=Set.of("failure","cloud_error","delivery_failed","placement_attempt_limit","print_stalled","material_queue_failed","material_craft_recovery_required","build_start_failed").contains(type)||type.equals("paused")&&event.has("reason")&&!event.get("reason").getAsString().startsWith("玩家");
            if(errorsOnly&&!bad)continue;
            String text=event.has("message")?event.get("message").getAsString():event.has("reason")?event.get("reason").getAsString():event.has("detail")?event.get("detail").getAsString():type;
            list.add((event.has("at")?event.get("at").getAsString():"")+" · "+type+" · "+text);
        }
        if(list.size()==2)list.add("暂无符合筛选条件的事件。");return list;
    }
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        var font=net.minecraft.client.Minecraft.getInstance().font;var all=new ArrayList<net.minecraft.util.FormattedCharSequence>();
        if(!error.isEmpty())all.addAll(font.split(Component.literal("操作未完成 · "+error),w-24));
        for(String line:lines())if(!line.isBlank())all.addAll(font.split(Component.literal(line),Math.max(30,w-24)));
        int pages=Math.max(1,(all.size()+rows-1)/rows);page=Math.clamp(page,0,pages-1);int at=y+60;
        for(int i=page*rows;i<Math.min(all.size(),(page+1)*rows);i++){g.text(font,all.get(i),x+12,at,HubTheme.TEXT);at+=12;}
        HubTheme.text(g,font,(page+1)+" / "+pages,x+205,y+h-22,Math.max(20,w-325),HubTheme.MUTED);
    }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){page=Math.max(0,page-(int)Math.signum(vertical));return true;}
}
