package dev.cloudflight.ui.building;

import dev.cloudflight.FlightClient;
import dev.cloudflight.building.*;
import dev.cloudflight.compat.MinecraftCompat;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.NavTab;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Dedicated top-level building section, using the same shell styling as the warehouse. */
public final class BuildScreen extends Screen {
    private final HubShellScreen parent;
    private final FlightClient app;
    private int left,top,w,h,page,rows;
    private String draft="",error="",selectedId="";
    private List<BuildProjectData.Project> projects=List.of();
    private EditBox name;
    public BuildScreen(HubShellScreen parent){super(Component.literal("TSL Hub · 自动建造"));this.parent=parent;app=parent.app();}
    public static Runnable openAction(HubShellScreen parent){return ()->MinecraftCompat.setScreen(Minecraft.getInstance(),new BuildScreen(parent));}
    private HubButton button(String label,int x,int y,int width,HubButton.Variant style,Runnable action){
        return addRenderableWidget(new HubButton(label,x,y,width,20,style,action));
    }
    private void navigate(NavTab tab){MinecraftCompat.setScreen(minecraft,parent);parent.openTab(tab);}
    private void refresh(){
        if(!BuildProjects.supported()){projects=List.of();return;}
        projects=BuildProjects.list();var selected=BuildProjects.selected();selectedId=selected==null?"":selected.id();
        if(!BuildProjects.warning().isEmpty())error=BuildProjects.warning();
    }
    @Override protected void init(){
        left=Math.max(4,(width-Math.min(960,width-8))/2);top=Math.max(4,(height-Math.min(580,height-8))/2);
        w=width-left*2;h=height-top*2;refresh();
        int count=app.warehouse().admin()?5:4,navW=Math.max(38,(w-102-(count-1)*4)/count),x=left+74;
        button("云端仓库",x,top+4,navW,HubButton.Variant.TAB,()->navigate(NavTab.WAREHOUSE));x+=navW+4;
        button("自动建造",x,top+4,navW,HubButton.Variant.TAB_ACTIVE,()->{});x+=navW+4;
        button("日常助手",x,top+4,navW,HubButton.Variant.TAB,()->navigate(NavTab.ASSISTANT));x+=navW+4;
        if(app.warehouse().admin()){button("管理台",x,top+4,navW,HubButton.Variant.TAB,()->navigate(NavTab.ADMIN));x+=navW+4;}
        button("设置与更新",x,top+4,navW,HubButton.Variant.TAB,()->navigate(NavTab.SETTINGS));
        button("×",left+w-26,top+4,20,HubButton.Variant.GHOST,this::onClose);
        if(!BuildProjects.supported())return;
        name=new EditBox(font,left+12,top+43,Math.max(80,w-118),20,Component.literal("建筑名称"));
        name.setMaxLength(48);name.setHint(Component.literal("建筑名称 · 使用当前摆放的投影"));name.setValue(draft);name.setResponder(text->draft=text);addRenderableWidget(name);
        button("创建建筑",left+w-98,top+43,86,HubButton.Variant.PRIMARY,()->{
            try{BuildProjects.create(draft);draft="";error="";page=0;rebuildWidgets();}catch(Exception e){error=FlightClient.message(e);}
        });
        int listW=Math.min(220,Math.max(120,w/3));rows=Math.max(1,(h-143)/35);page=Math.clamp(page,0,Math.max(0,(projects.size()-1)/rows));
        for(int i=0;i<rows && page*rows+i<projects.size();i++){
            var project=projects.get(page*rows+i);
            button(project.name(),left+12,top+84+i*35,listW-8,project.id().equals(selectedId)?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.select(project.id());error="";rebuildWidgets();}catch(Exception e){error=FlightClient.message(e);}
            }).tooltip(project.status()+"\n"+project.dimension());
        }
        if(projects.size()>rows){
            button("上一页",left+12,top+h-51,64,HubButton.Variant.GHOST,()->{page=Math.max(0,page-1);rebuildWidgets();});
            button("下一页",left+80,top+h-51,64,HubButton.Variant.GHOST,()->{page++;rebuildWidgets();});
        }
        var selected=BuildProjects.selected();
        if(selected!=null){
            int detailX=left+listW+23;
            int available=w-listW-45,bindW=Math.min(88,available/2),resumeW=Math.min(180,available-bindW-6);
            boolean continuous=BuildProjects.data().directPlacement(BuildProjects.scope());
            button("连续打印（V3）："+(continuous?"开启":"关闭"),detailX,top+h-82,Math.min(274,available),HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.directPlacement(!continuous);error="";rebuildWidgets();}catch(Exception e){error=FlightClient.message(e);}
            }).tooltip("服务器支持完整状态打印时开启：边移动边打印，保持视角。按服务器和玩家保存，补货仍原地站稳后进行。");
            button((selected.phase().equals("complete")?"复核建筑":"继续建造")+" ("+BuildInput.resumeLabel()+")",detailX,top+h-55,resumeW,HubButton.Variant.PRIMARY,()->{
                try{BuildProjects.resume(selected.id());}catch(Exception e){error=FlightClient.message(e);}
            });
            button("更换乐魂",detailX+resumeW+6,top+h-55,bindW,HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.bindCurrentMount(selected.id());error="已绑定当前乐魂，可继续建造";rebuildWidgets();}catch(Exception e){error=FlightClient.message(e);}
            }).tooltip("暂停后，绑定当前合格驾驶位；保留建筑进度和施工记录。未结清订单时不能更换。");
        }
    }
    @Override public void tick(){
        if(minecraft.player==null || minecraft.level==null){MinecraftCompat.setScreen(minecraft,null);return;}
        if(BuildProjects.supported() && GhastBuilder.active())MinecraftCompat.setScreen(minecraft,null);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float delta){
        g.fill(0,0,width,height,HubTheme.BACKDROP);HubTheme.panel(g,left,top,w,h,HubTheme.SHELL,HubTheme.BORDER);
        g.fill(left+1,top+1,left+w-1,top+28,HubTheme.HEADER);HubTheme.text(g,font,"TSL Hub",left+8,top+11,60,HubTheme.ACCENT);
        if(!BuildProjects.supported())HubTheme.text(g,font,"自动建造需要启用 Litematica 投影与 EMT 打印器",left+15,top+50,w-30,HubTheme.WARN);
        else {
            int listW=Math.min(220,Math.max(120,w/3)),dx=left+listW+23,dw=w-listW-38;
            g.fill(left+listW+10,top+76,left+listW+11,top+h-33,HubTheme.BORDER);
            var p=BuildProjects.selected();
            if(p==null)HubTheme.text(g,font,"先摆好投影，再创建建筑工程。",dx,top+92,dw,HubTheme.MUTED);
            else {
                String dimension=switch(p.dimension()){case "minecraft:overworld"->"主世界";case "minecraft:the_nether"->"下界";case "minecraft:the_end"->"末地";default->p.dimension();};
                String origin=p.placement().has("origin")?p.placement().get("origin").toString():"";
                var lines=List.of(p.name(),"状态 · "+p.status(),"位置 · "+dimension+" "+origin,
                    "当前施工层 · "+(p.phase().equals("ready")?"待核算":"Y"+p.layer()),"当前任务确认放置 · "+p.confirmed()+" 格", "待建 · "+(p.phase().equals("ready")?"待核算":p.remaining()+" 格"),
                    "施工记录 · "+p.journals().size()+" 次", "施工期间锁定手动移动、视角、点击与滚轮。",
                    "Esc 退出自动搭建 · "+BuildInput.resumeLabel()+" 恢复所选建筑", "未结清订单会保留，核对完成才允许继续取货。");
                int y=top+86;
                for(String line:lines)for(var wrapped:font.split(Component.literal(line),Math.max(30,dw))){if(y>top+h-105)break;g.text(font,wrapped,dx,y,line.equals(p.name())?HubTheme.TEXT:HubTheme.MUTED);y+=13;}
            }
        }
        if(!error.isEmpty())HubTheme.text(g,font,error,left+12,top+h-23,w-24,HubTheme.WARN);
        else HubTheme.text(g,font,"每个建筑保存投影位置、变换、进度与独立施工日志",left+12,top+h-23,w-24,HubTheme.FAINT);
        super.extractRenderState(g,mx,my,delta);
    }
    @Override public boolean keyPressed(KeyEvent event){
        if(BuildInput.resumeKey()!=null && BuildInput.resumeKey().matches(event)){
            try{BuildProjects.resumeSelected();}catch(Exception e){error=FlightClient.message(e);}return true;
        }
        return super.keyPressed(event);
    }
    @Override public void onClose(){MinecraftCompat.setScreen(Minecraft.getInstance(),parent);}
    @Override public boolean isPauseScreen(){return false;}
}
