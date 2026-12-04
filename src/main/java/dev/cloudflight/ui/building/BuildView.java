package dev.cloudflight.ui.building;

import dev.cloudflight.FlightClient;
import dev.cloudflight.building.*;
import dev.cloudflight.compat.MinecraftCompat;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Building content hosted by the same shell, navigation and footer as every other tab. */
public final class BuildView implements HubView {
    private HubShellScreen shell;
    private int left,top,w,h,page,rows;
    private String draft="",error="",selectedId="";
    private List<BuildProjectData.Project> projects=List.of();
    private HubButton button(String label,int x,int y,int width,HubButton.Variant style,Runnable action){
        return shell.button(label,x,y,width,20,style,action);
    }
    private void refresh(){
        if(!BuildProjects.supported()){projects=List.of();return;}
        projects=BuildProjects.list();var selected=BuildProjects.selected();selectedId=selected==null?"":selected.id();
        if(!BuildProjects.warning().isEmpty())error=BuildProjects.warning();
    }
    @Override public void init(HubShellScreen shell,int x,int y,int width,int height){
        this.shell=shell;left=x;top=y;w=width;h=height;refresh();
        if(!BuildProjects.supported())return;
        var name=new EditBox(shell.fontRenderer(),left+12,top+15,Math.max(80,w-118),20,Component.literal("建筑名称"));
        name.setMaxLength(48);name.setHint(Component.literal("建筑名称 · 使用当前摆放的投影"));name.setValue(draft);name.setResponder(text->draft=text);shell.widget(name);
        button("创建建筑",left+w-98,top+15,86,HubButton.Variant.PRIMARY,()->{
            try{BuildProjects.create(draft);draft="";error="";page=0;shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}
        });
        int listW=Math.min(220,Math.max(120,w/3));rows=Math.max(1,(h-93)/35);page=Math.clamp(page,0,Math.max(0,(projects.size()-1)/rows));
        for(int i=0;i<rows && page*rows+i<projects.size();i++){
            var project=projects.get(page*rows+i);
            button(project.name(),left+12,top+56+i*35,listW-8,project.id().equals(selectedId)?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.select(project.id());error="";shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}
            }).tooltip(project.status()+"\n"+project.dimension());
        }
        if(projects.size()>rows){
            button("上一页",left+12,top+h-29,64,HubButton.Variant.GHOST,()->{page=Math.max(0,page-1);shell.rebuildPreservingFocus();});
            button("下一页",left+80,top+h-29,64,HubButton.Variant.GHOST,()->{page++;shell.rebuildPreservingFocus();});
        }
        var selected=BuildProjects.selected();
        if(selected!=null){
            int detailX=left+listW+23;
            int available=w-listW-45,bindW=Math.min(88,available/2),resumeW=Math.min(180,available-bindW-6);
            boolean continuous=BuildProjects.data().directPlacement(BuildProjects.scope());
            button("连续打印（V3）："+(continuous?"开启":"关闭"),detailX,top+h-60,Math.min(274,available),HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.directPlacement(!continuous);error="";shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}
            }).tooltip("服务器支持完整状态打印时开启：边移动边打印，保持视角。按服务器和玩家保存，补货仍原地站稳后进行。");
            button((selected.phase().equals("complete")?"复核建筑":"继续建造")+" ("+BuildInput.resumeLabel()+")",detailX,top+h-33,resumeW,HubButton.Variant.PRIMARY,()->{
                try{BuildProjects.resume(selected.id());}catch(Exception e){error=FlightClient.message(e);}
            });
            button("更换乐魂",detailX+resumeW+6,top+h-33,bindW,HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.bindCurrentMount(selected.id());error="已绑定当前乐魂，可继续建造";shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}
            }).tooltip("暂停后，绑定当前合格驾驶位；保留建筑进度和施工记录。未结清订单时不能更换。");
        }
    }
    @Override public void tick(){
        if(BuildProjects.supported() && GhastBuilder.active())MinecraftCompat.setScreen(Minecraft.getInstance(),null);
    }
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float delta,int x,int y,int width,int height){
        var font=shell.fontRenderer();
        if(!BuildProjects.supported()){HubTheme.text(g,font,"自动建造需要启用 Litematica 投影与 EMT 打印器",left+15,top+22,w-30,HubTheme.WARN);return;}
        int listW=Math.min(220,Math.max(120,w/3)),dx=left+listW+23,dw=w-listW-38;
        g.fill(left+listW+10,top+48,left+listW+11,top+h-11,HubTheme.BORDER);
        var p=BuildProjects.selected();
        if(p==null){HubTheme.text(g,font,"先摆好投影，再创建建筑工程。",dx,top+64,dw,HubTheme.MUTED);return;}
        String dimension=switch(p.dimension()){case "minecraft:overworld"->"主世界";case "minecraft:the_nether"->"下界";case "minecraft:the_end"->"末地";default->p.dimension();};
        String origin=p.placement().has("origin")?p.placement().get("origin").toString():"";
        var lines=List.of(p.name(),"状态 · "+p.status(),"位置 · "+dimension+" "+origin,
            "当前施工层 · "+(p.phase().equals("ready")?"待核算":"Y"+p.layer()),"当前任务确认放置 · "+p.confirmed()+" 格", "待建 · "+(p.phase().equals("ready")?"待核算":p.remaining()+" 格"),
            "施工记录 · "+p.journals().size()+" 次", "施工期间锁定手动移动、视角、点击与滚轮。",
            "Esc 退出自动搭建 · "+BuildInput.resumeLabel()+" 恢复所选建筑", "未结清订单会保留，核对完成才允许继续取货。");
        int lineY=top+58;
        for(String line:lines)for(var wrapped:font.split(Component.literal(line),Math.max(30,dw))){if(lineY>top+h-83)break;g.text(font,wrapped,dx,lineY,line.equals(p.name())?HubTheme.TEXT:HubTheme.MUTED);lineY+=13;}
    }
    @Override public boolean keyPressed(KeyEvent event){
        if(BuildProjects.supported() && BuildInput.resumeKey()!=null && BuildInput.resumeKey().matches(event)){
            try{BuildProjects.resumeSelected();}catch(Exception e){error=FlightClient.message(e);}return true;
        }
        return false;
    }
    @Override public String statusText(){return error.isEmpty()?"每个建筑保存投影位置、变换、进度与独立施工日志":error;}
    @Override public boolean statusError(){return !error.isEmpty();}
}
