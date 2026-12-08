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
    private HubButton previous,nextPage;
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
        else if(mode==Mode.DETAILS)shell.button("断线续建："+(BuildAutoResume.enabled(id)?"开":"关"),x+100,y+30,Math.max(48,Math.min(140,w-192)),20,HubButton.Variant.SECONDARY,()->{try{BuildAutoResume.toggle(id);shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}}).tooltip("开启后，重新进服等待云仓和机器人就绪，核对原单后恢复本工程；最长等待5分钟。主动暂停会取消本轮续建。");
        else shell.button("查看材料",x+100,y+30,76,20,HubButton.Variant.SECONDARY,()->shell.openModal(new BuildMaterialsModal(id)));
        var project=BuildProjects.data().get(id);
        if(mode==Mode.DETAILS && project!=null && w>=350){
            var type=shell.button(project.type().label,x+Math.min(246,(w+90)/2),y+30,76,20,HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.setType(id,project.type()==BuildProjectData.Type.BUILDING?BuildProjectData.Type.MAP_ART:BuildProjectData.Type.BUILDING);shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}
            });type.tooltip("切换工程建筑类型");type.active=project.journals().isEmpty()&&!project.unresolvedOrder()&&!project.placement().has("localMapFile");
        }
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
            String reason=BuildProjects.deleteBlocker(id);remove.active=reason.isEmpty();remove.tooltip(reason.isEmpty()?"删除前再次确认；已建建筑与历史档案保留":reason);
        }
        rows=Math.max(1,(h-98)/12);
        previous=shell.button("上一页",x+w-110,y+h-28,46,20,HubButton.Variant.GHOST,()->page=Math.max(0,page-1));
        nextPage=shell.button("下一页",x+w-58,y+h-28,46,20,HubButton.Variant.GHOST,()->page++);
    }
    @Override public void tick(){var job=BuildProjects.checking();var flow=BuildProjects.workflow();String next=(job==null?"":job.projectId()+job.done())+BuildProjects.materialBusy()+BuildProjects.materialPending(id)+flow.label()+flow.hint()+flow.enabled();if(!next.equals(revision)){revision=next;shell.rebuildPreservingFocus();}}
    private List<String> lines(){
        if(mode==Mode.DETAILS){
            var formatted=new ArrayList<String>();
            for(String raw:BuildProjects.details(id))formatted.add(humanizeDetail(raw));
            return formatted;
        }
        var list=new ArrayList<String>();list.add("只显示当前建筑的最近记录；导出日志包包含完整施工事件。");list.add(BuildProjects.historyStatus(id));
        for(var event:BuildProjects.recent(id)){
            String type=event.has("type")?event.get("type").getAsString():"event";
            boolean bad=Set.of("failure","cloud_error","delivery_failed","placement_attempt_limit","print_stalled","material_queue_failed","material_craft_recovery_required","build_start_failed","placement_deferred").contains(type)||type.equals("paused")&&event.has("reason")&&!event.get("reason").getAsString().startsWith("玩家");
            if(errorsOnly&&!bad)continue;
            String text=event.has("message")?event.get("message").getAsString():event.has("reason")?event.get("reason").getAsString():event.has("detail")?event.get("detail").getAsString():type;
            if(type.equals("placement_deferred"))text=(event.has("final")&&event.get("final").getAsBoolean()?"补试后遗留":"延后一层补试")+" · "+(event.has("position")?event.get("position").getAsString():"")+" · "+text;
            String when=event.has("at")?formatTime(event.get("at").getAsString()):"";
            list.add((when.isEmpty()?"":when+" · ")+text);
        }
        if(list.size()==2)list.add("暂无符合筛选条件的记录。");return list;
    }
    static String formatTime(String iso){
        if(iso==null||iso.isBlank())return "";
        try{return java.time.Instant.parse(iso).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"));}
        catch(RuntimeException e){return iso;}
    }
    private static String humanizeDetail(String line){
        if(line.startsWith("创建 · "))return "创建时间 · "+formatTime(line.substring(5));
        if(line.startsWith("最近记录 · "))return "最近更新 · "+formatTime(line.substring(7));
        if(line.startsWith("源文件校验 · ")&&line.length()>22)return "源文件校验 · "+line.substring(8,20)+"…（完整值见复制诊断）";
        return line.replace(" null"," 未记录").replace("· null","· 无");
    }
    /** Missing results stay explicitly unverified, including interrupted scans and old saved checks. */
    static List<BuildStartCheck.Row> checklist(List<BuildStartCheck.Row> recorded,boolean finished,List<String> blockers){
        String[][] required={
            {"服务器与维度","进入工程保存的服务器与维度"},{"乐魂位置","坐在合格乐魂驾驶位；原订单恢复需在原乐魂背顶"},
            {"挽具附魔","挽具需要安宁 I、稚形 III"},{"胸部装备","胸甲或鞘翅需要延展 IV"},{"实际交互距离","装备生效后至少 6.5 格"},
            {"乐魂稳定状态","服务器已关闭乐魂 AI"},{"乐魂体型","稚形 III 已生效，乐魂宽度不超过 2.1 格"},{"乐魂安全","乐魂存活，未着火、未窒息"},
            {"角色安全","生命值至少 10，饥饿值大于 6"},{"背包窗口与光标","关闭容器并放回鼠标上的物品"},
            {"云仓登录","登录云仓"},{"默认仓库","当前所选仓库与默认仓库一致"},{"其他自动任务","开工前停止自动飞行与自动修装备"},{"云仓合成回执","核对原合成任务，未确认时不能重复下单"},{"投影绑定","工程投影文件、位置、变换与显示可以恢复"},
            {"完整现场核算","投影覆盖区域已加载，全部方块可核算"},{"建材空间","首次至少 27 空格；恢复时计入本工程已有建材"},
            {"云仓连接","等待云仓在线状态查询结果"},{"云仓材料","核对随身材料、云仓库存与缺口合成能力"}
        };
        var result=new ArrayList<>(recorded);
        for(var requirement:required)if(result.stream().noneMatch(r->r.name().equals(requirement[0])))result.add(new BuildStartCheck.Row(finished?"未检测":"待检测",requirement[0],finished?"本次未完成此项；处理未通过项后重新检测。要求："+requirement[1]:requirement[1]));
        for(String blocker:blockers)if(result.stream().noneMatch(r->r.detail().equals(blocker)))result.add(new BuildStartCheck.Row("未通过","当前条件",blocker));
        result.sort(Comparator.comparingInt(r->r.state().equals("未通过")?0:r.state().equals("通过")?2:1));
        return List.copyOf(result);
    }
    private List<BuildStartCheck.Row> checkRows(){
        var job=BuildProjects.checking();return checklist(BuildProjects.checkRows(id),job!=null&&job.projectId().equals(id)?job.done():BuildProjects.data().check(id).has("summary"),BuildProjects.blockers());
    }
    private static int checkColor(String state){return state.equals("通过")?HubTheme.SUCCESS:state.equals("未通过")?HubTheme.DANGER:HubTheme.WARN;}
    public static void checkIcon(GuiGraphicsExtractor g,int x,int y,String state,int color){
        if(state.equals("通过")){
            g.fill(x,y+3,x+2,y+5,color);g.fill(x+2,y+5,x+4,y+7,color);
            for(int i=0;i<5;i++)g.fill(x+3+i,y+5-i,x+5+i,y+7-i,color);
        }else if(state.equals("未通过"))for(int i=0;i<8;i++){g.fill(x+i,y+i,x+i+2,y+i+2,color);g.fill(x+7-i,y+i,x+9-i,y+i+2,color);}
        else{g.fill(x+4,y,x+6,y+5,color);g.fill(x+4,y+7,x+6,y+9,color);}
    }
    private void renderChecks(GuiGraphicsExtractor g,int x,int y,int w,int h){
        var font=net.minecraft.client.Minecraft.getInstance().font;var checks=checkRows();var job=BuildProjects.checking();var saved=BuildProjects.data().check(id);
        String summary=job!=null&&job.projectId().equals(id)?job.status():saved.has("summary")?"上次检测 · "+saved.get("summary").getAsString():"点击重新检测；检测通过后再确认开始建造";
        HubTheme.text(g,font,error.isEmpty()?summary:"操作未完成 · "+error,x+12,y+60,w-24,error.isEmpty()?HubTheme.TEXT:HubTheme.DANGER);
        long pass=checks.stream().filter(r->r.state().equals("通过")).count(),fail=checks.stream().filter(r->r.state().equals("未通过")).count();
        HubTheme.text(g,font,"通过 "+pass+" 项 · 未通过 "+fail+" 项 · 其余 "+(checks.size()-pass-fail)+" 项待确认；未通过项优先",x+12,y+74,w-24,fail>0?HubTheme.DANGER:HubTheme.MUTED);
        int capacity=Math.max(36,h-139),used=0;var pages=new ArrayList<List<BuildStartCheck.Row>>();var current=new ArrayList<BuildStartCheck.Row>();
        for(var row:checks){int height=Math.min(capacity,24+12*Math.max(1,font.split(Component.literal(row.detail()),Math.max(30,w-56)).size()));if(!current.isEmpty()&&used+height+4>capacity){pages.add(current);current=new ArrayList<>();used=0;}current.add(row);used+=height+4;}if(!current.isEmpty())pages.add(current);
        page=Math.clamp(page,0,Math.max(0,pages.size()-1));int at=y+91;
        if(!pages.isEmpty())for(var row:pages.get(page)){
            var detail=font.split(Component.literal(row.detail()),Math.max(30,w-56));int height=Math.min(capacity,24+12*Math.max(1,detail.size())),color=checkColor(row.state());
            HubTheme.panel(g,x+10,at,w-20,height,row.state().equals("未通过")?HubTheme.DANGER_BG:HubTheme.CARD,HubTheme.BORDER);
            checkIcon(g,x+18,at+7,row.state(),color);HubTheme.text(g,font,row.name()+" · "+row.state(),x+34,at+6,w-56,color);
            int lines=Math.max(1,(height-24)/12);for(int i=0;i<Math.min(lines,detail.size());i++){if(i==lines-1&&detail.size()>lines)HubTheme.text(g,font,"完整原因请点击复制诊断",x+34,at+20+i*12,w-56,HubTheme.MUTED);else g.text(font,detail.get(i),x+34,at+20+i*12,HubTheme.TEXT);}at+=height+4;
        }
        HubTheme.text(g,font,"只读检测，不取货、不合成、不放置 · 关闭后继续检测",x+12,y+h-43,w-24,HubTheme.MUTED);
        previous.active=page>0;nextPage.active=page+1<pages.size();HubTheme.text(g,font,(page+1)+" / "+Math.max(1,pages.size()),x+205,y+h-22,Math.max(20,w-325),HubTheme.MUTED);
    }
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        if(mode==Mode.CHECK){renderChecks(g,x,y,w,h);return;}
        var font=net.minecraft.client.Minecraft.getInstance().font;var all=new ArrayList<net.minecraft.util.FormattedCharSequence>();
        if(!error.isEmpty())all.addAll(font.split(Component.literal("操作未完成 · "+error),w-24));
        for(String line:lines())if(!line.isBlank())all.addAll(font.split(Component.literal(line),Math.max(30,w-24)));
        int pages=Math.max(1,(all.size()+rows-1)/rows);page=Math.clamp(page,0,pages-1);int at=y+60;
        for(int i=page*rows;i<Math.min(all.size(),(page+1)*rows);i++){g.text(font,all.get(i),x+12,at,HubTheme.TEXT);at+=12;}
        HubTheme.text(g,font,(page+1)+" / "+pages,x+205,y+h-22,Math.max(20,w-325),HubTheme.MUTED);
    }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){page=Math.max(0,page-(int)Math.signum(vertical));return true;}
}
