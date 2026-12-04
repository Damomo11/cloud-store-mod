package dev.cloudflight.ui.building;

import dev.cloudflight.FlightClient;
import dev.cloudflight.building.*;
import dev.cloudflight.compat.MinecraftCompat;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** One building workflow inside the shared shell, with checks before starting and persistent stop details. */
public final class BuildView implements HubView {
    private HubShellScreen shell;
    private int left,top,w,h,page,rows,scroll,lineCount,checkTicks;
    private String draft="",message="",selectedId="";
    private boolean messageError;
    private List<BuildProjectData.Project> projects=List.of();
    private List<String> blockers=List.of();
    private HubButton start;
    private HubButton button(String label,int x,int y,int width,HubButton.Variant style,Runnable action){
        return shell.button(label,x,y,width,20,style,action);
    }
    private void message(String text,boolean error){message=text;messageError=error;}
    private void failure(Exception error){message(FlightClient.message(error),true);scroll=0;}
    private void refresh(){
        if(!BuildProjects.supported()){projects=List.of();return;}
        projects=BuildProjects.list();var selected=BuildProjects.selected();String id=selected==null?"":selected.id();
        if(!id.equals(selectedId))scroll=0;selectedId=id;
        if(!BuildProjects.warning().isEmpty())message(BuildProjects.warning(),true);
        updateChecks();
    }
    private void updateChecks(){
        try{blockers=BuildProjects.blockers();}catch(RuntimeException error){blockers=List.of(FlightClient.message(error));}
        if(start!=null){start.active=blockers.isEmpty();start.tooltip(blockers.isEmpty()?"恢复保存的投影位置，核对现场和原订单后继续。":String.join("\n",blockers));}
    }
    private void resume(){
        try{BuildProjects.resumeSelected();message("",false);}catch(Exception e){failure(e);updateChecks();}
    }
    @Override public void init(HubShellScreen shell,int x,int y,int width,int height){
        this.shell=shell;left=x;top=y;w=width;h=height;start=null;refresh();
        if(!BuildProjects.supported())return;
        var name=new EditBox(shell.fontRenderer(),left+12,top+15,Math.max(80,w-118),20,Component.literal("建筑名称"));
        name.setMaxLength(48);name.setHint(Component.literal("建筑名称（可留空）· 使用选中的投影"));name.setValue(draft);name.setResponder(text->draft=text);shell.widget(name);
        button("创建建筑",left+w-98,top+15,86,HubButton.Variant.PRIMARY,()->{
            try{BuildProjects.create(draft);draft="";message("建筑已创建，请查看开工检查后开始",false);page=0;shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}
        }).tooltip("先在 Litematica 中选中并启用投影。工程会保存投影位置、变换和源文件，继续时自动恢复。");
        int listW=Math.min(220,Math.max(120,w/3));rows=Math.max(1,(h-93)/35);page=Math.clamp(page,0,Math.max(0,(projects.size()-1)/rows));
        for(int i=0;i<rows && page*rows+i<projects.size();i++){
            var project=projects.get(page*rows+i);
            button(project.name(),left+12,top+56+i*35,listW-8,project.id().equals(selectedId)?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.select(project.id());message("",false);scroll=0;shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}
            }).tooltip(project.status()+"\n"+project.dimension()+(project.unresolvedOrder()?"\n原取货单待核对":""));
        }
        if(projects.size()>rows){
            var previous=button("上一页",left+12,top+h-29,64,HubButton.Variant.GHOST,()->{page--;shell.rebuildPreservingFocus();});previous.active=page>0;
            var next=button("下一页",left+80,top+h-29,64,HubButton.Variant.GHOST,()->{page++;shell.rebuildPreservingFocus();});next.active=(page+1)*rows<projects.size();
        }
        var selected=BuildProjects.selected();
        if(selected!=null){
            int dx=left+listW+23,available=w-listW-45,bindW=Math.min(88,available/2),resumeW=Math.min(180,available-bindW-6);
            boolean continuous=BuildProjects.data().directPlacement(BuildProjects.scope());
            button("连续打印："+(continuous?"开":"关"),dx,top+h-60,Math.max(54,available-88),HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.directPlacement(!continuous);message("",false);shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}
            }).tooltip("服务器支持完整状态打印时开启，可边移动边打印。只在确需修正时停靠，补货始终原地站在乐魂背顶。");
            button("复制诊断",dx+available-82,top+h-60,82,HubButton.Variant.SECONDARY,()->{
                try{shell.setClipboard(BuildProjects.diagnostics());message("已复制工程、检查项、中断原因和原单信息，可直接反馈",false);}catch(Exception e){failure(e);}
            }).tooltip("只复制到本机剪贴板，不发送消息。包含具体原因、现场、版本与未结订单，不包含登录凭证。");
            String label=selected.phase().equals("ready")?"开始建造":selected.phase().equals("complete")?"复核建筑":selected.unresolvedOrder()?"核对并继续":"继续建造";
            start=button(label,dx,top+h-33,resumeW,HubButton.Variant.PRIMARY,this::resume);
            var bind=button("更换乐魂",dx+resumeW+6,top+h-33,bindW,HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.bindCurrentMount(selected.id());message("已绑定当前乐魂，可继续建造",false);shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}
            });
            bind.active=!selected.unresolvedOrder();
            bind.tooltip(selected.unresolvedOrder()?"原单尚未结清，必须先回原乐魂核对，暂不能更换。":"坐进新的合格驾驶位后绑定；建筑进度与施工记录会保留。");
            updateChecks();
        }
    }
    @Override public void tick(){
        if(!BuildProjects.supported())return;
        if(GhastBuilder.active()){MinecraftCompat.setScreen(Minecraft.getInstance(),null);return;}
        if(++checkTicks%10==0)updateChecks();
    }
    private int visibleLines(){return Math.max(1,(h-145)/13);}
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float delta,int x,int y,int width,int height){
        var font=shell.fontRenderer();
        if(!BuildProjects.supported()){
            int yLine=top+22;
            for(var line:font.split(Component.literal(dev.cloudflight.compat.PrinterCapabilities.unavailableReason()),Math.max(30,w-30))){g.text(font,line,left+15,yLine,HubTheme.WARN);yLine+=13;}
            return;
        }
        int listW=Math.min(220,Math.max(120,w/3)),dx=left+listW+23,dw=w-listW-38;
        g.fill(left+listW+10,top+48,left+listW+11,top+h-11,HubTheme.BORDER);
        var p=BuildProjects.selected();var lines=new ArrayList<String>();
        if(!message.isEmpty())lines.add((messageError?"操作未完成 · ":"")+message);
        if(p==null){
            lines.add("1. 在 Litematica 中摆好并选中投影。");lines.add("2. 创建建筑，查看开工检查。");
            lines.add("3. 坐进合格乐魂驾驶位后开始。");
        }else{
            lines.add(p.name());
            var stop=BuildProjects.data().interruption(p.id());
            if(stop!=null){
                lines.add(stop.advice().title()+" · "+BuildFeedback.phaseName(stop.phase())+" · Y"+stop.layer());
                lines.add("原因 · "+stop.reason());lines.add("当时正在 · "+stop.step());lines.add("下一步 · "+stop.advice().next());
                for(var cleanup:stop.cleanupFailures())lines.add("停止操作待核对 · "+cleanup);
            }
            lines.add("状态 · "+p.status());
            if(p.unresolvedOrder())lines.add("原取货单待核对；继续时先对账，不会直接重下单。");
            lines.add(blockers.isEmpty()?"开工检查已通过；开始时会复核投影文件与现场。":"开工前需处理 · "+blockers.getFirst());
            String dimension=switch(p.dimension()){case "minecraft:overworld"->"主世界";case "minecraft:the_nether"->"下界";case "minecraft:the_end"->"末地";default->p.dimension();};
            lines.add("位置 · "+dimension+" "+(p.placement().has("origin")?p.placement().get("origin").toString():""));
            boolean unknown=p.phase().equals("ready") || p.phase().equals("scan") || p.phase().equals("paused") && stop!=null && (stop.phase().equals("scan") || stop.phase().equals("start"));
            lines.add("施工层 · "+(unknown?"待核算":"Y"+p.layer())+" · 待建 "+(unknown?"待核算":p.remaining()+" 格"));
            lines.add("最近运行确认 · "+p.confirmed()+" 格 · 施工记录 "+p.journals().size()+" 次");
        }
        for(String blocker:blockers)lines.add("未通过 · "+blocker);
        lines.add("开工后锁定手动操作；Esc 暂停，"+BuildInput.resumeLabel()+" 恢复所选建筑。");
        lines.add("补货自动原地站上乐魂背顶；不要移动坐骑或更换绑定。");
        var wrapped=new ArrayList<net.minecraft.util.FormattedCharSequence>();
        for(String line:lines)wrapped.addAll(font.split(Component.literal(line),Math.max(30,dw)));
        lineCount=wrapped.size();scroll=Math.clamp(scroll,0,Math.max(0,lineCount-visibleLines()));
        int lineY=top+58;
        for(int i=scroll;i<Math.min(lineCount,scroll+visibleLines());i++){g.text(font,wrapped.get(i),dx,lineY,HubTheme.TEXT);lineY+=13;}
        if(lineCount>visibleLines())HubTheme.text(g,font,"滚轮查看详情 · "+(scroll+1)+"/"+lineCount,dx,top+h-78,dw,HubTheme.MUTED);
    }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){
        int listW=Math.min(220,Math.max(120,w/3));
        if(mx<left+listW+12 || mx>left+w || my<top+48 || my>top+h-72 || lineCount<=visibleLines())return false;
        scroll=Math.clamp(scroll-(int)Math.signum(vertical)*3,0,Math.max(0,lineCount-visibleLines()));return true;
    }
    @Override public boolean keyPressed(KeyEvent event){
        if(BuildProjects.supported() && BuildInput.resumeKey()!=null && BuildInput.resumeKey().matches(event)){
            resume();return true;
        }
        return false;
    }
    @Override public String statusText(){
        if(!message.isEmpty())return message;
        if(!blockers.isEmpty())return "开工前需处理 · "+blockers.getFirst();
        return "摆好投影 → 创建建筑 → 开始建造；Esc 暂停，"+BuildInput.resumeLabel()+" 恢复";
    }
    @Override public boolean statusError(){return !message.isEmpty()?messageError:!blockers.isEmpty();}
}
