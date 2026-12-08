package dev.cloudflight.ui.building;

import dev.cloudflight.FlightClient;
import dev.cloudflight.building.BuildProjects;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Single-screen building creation: pick a placed schematic, adjust name if needed, create and check. */
public final class BuildCreateModal implements ModalDialog {
    private SchematicPlacement choice;
    private String name="",error="";
    private boolean customName,map;
    private String source="",origin="",rotation="NONE",mirror="NONE";
    private void type(HubShellScreen shell,boolean next){map=next;error="";shell.rebuildPreservingFocus();}

    private int page;
    @Override public String title(){return "新建自动建造工程";}
    @Override public int preferredWidth(){return 500;}
    @Override public int preferredHeight(){return 348;}
    @Override public void init(HubShellScreen shell,int x,int y,int w,int h){
        shell.button("普通建筑",x+12,y+3,(w-28)/2,20,map?HubButton.Variant.SECONDARY:HubButton.Variant.TAB_ACTIVE,()->type(shell,false));
        shell.button("立体地图画",x+16+(w-28)/2,y+3,(w-28)/2,20,map?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->type(shell,true));
        if(map){mapForm(shell,x,y+25,w,h-25);return;}
        ordinary(shell,x,y+25,w,h-25);
    }
    private void ordinary(HubShellScreen shell,int x,int y,int w,int h){
        var placements=BuildProjects.placements();
        if(placements.isEmpty()){
            choice=null;
            shell.button("关闭",x+12,y+h-28,76,20,HubButton.Variant.GHOST,shell::closeModal);
            shell.button("重新检测投影",x+w-124,y+h-28,112,20,HubButton.Variant.PRIMARY,()->{error="";shell.rebuildPreservingFocus();});
            return;
        }
        if(choice==null||!placements.contains(choice)){
            choice=placements.getFirst();
            if(!customName)name=clipName(choice.getName());
        }
        int listTop=y+28,listBottom=Math.max(listTop+32,y+h-92);
        int rows=Math.max(1,(listBottom-listTop)/34);
        int pages=Math.max(1,(placements.size()+rows-1)/rows);
        page=Math.clamp(page,0,pages-1);
        if(pages>1){
            var prev=shell.button("◀",x+w-60,y+5,22,18,HubButton.Variant.GHOST,()->{page--;shell.rebuildPreservingFocus();});prev.active=page>0;
            var next=shell.button("▶",x+w-34,y+5,22,18,HubButton.Variant.GHOST,()->{page++;shell.rebuildPreservingFocus();});next.active=page+1<pages;
        }
        for(int i=0;i<rows&&page*rows+i<placements.size();i++){
            var item=placements.get(page*rows+i);
            boolean picked=item==choice;
            String coords=item.getOrigin().toShortString();
            String label=item.getName()+"  ("+coords+")";
            var btn=shell.button(label,x+12,listTop+i*34,w-24,28,picked?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                choice=item;
                if(!customName)name=clipName(item.getName());
                error="";
                shell.rebuildPreservingFocus();
            });
            btn.badge(item.isEnabled()?"已启用":"已关闭",item.isEnabled()?HubTheme.SUCCESS_BG:HubTheme.CARD_ALT,item.isEnabled()?HubTheme.SUCCESS:HubTheme.MUTED);
            btn.tooltip("投影原点："+coords+"\n文件："+item.getSchematicFile()+"\n创建后会保存独立投影副本，不会影响原原理图文件");
        }
        shell.editBox("建筑名称","默认使用投影名称，可自定义",name,x+12,y+h-66,w-24,20,48,text->{name=text;customName=true;});
        shell.button("取消",x+12,y+h-28,76,20,HubButton.Variant.GHOST,shell::closeModal);
        var create=shell.button("创建并检查",x+w-116,y+h-28,104,20,HubButton.Variant.PRIMARY,()->{
            try{
                BuildProjects.create(name,choice);shell.closeModal();
                try{BuildProjects.prepareCheck();shell.showMessage("工程已创建，正在后台检查准备条件与材料",false);}
                catch(Exception e){shell.showMessage("工程已创建，但自动检查未启动："+FlightClient.message(e)+"；可点击检查重试",true);}
            }catch(Exception e){error=FlightClient.message(e);shell.rebuildPreservingFocus();}
        });
        create.tooltip("只创建工程并执行只读检查，不会自动取货或开始施工");
    }
    private void mapForm(HubShellScreen shell,int x,int y,int w,int h){
        if(origin.isEmpty())origin=BuildProjects.suggestedMapOrigin();
        shell.editBox("地图画文件","本地 .litematic 文件的完整路径",source,x+12,y+20,w-24,20,4096,text->source=text);
        shell.editBox("世界原点","X, Y, Z",origin,x+12,y+60,w-24,20,80,text->origin=text);
        shell.editBox("建筑名称","留空使用文件名",name,x+12,y+100,w-24,20,48,text->name=text);
        var rotations=List.of("NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90");
        var mirrors=List.of("NONE","LEFT_RIGHT","FRONT_BACK");
        shell.button("旋转 "+List.of("0°","90°","180°","270°").get(rotations.indexOf(rotation)),x+12,y+130,(w-28)/2,20,HubButton.Variant.SECONDARY,()->{rotation=rotations.get((rotations.indexOf(rotation)+1)%4);shell.rebuildPreservingFocus();});
        shell.button("镜像 "+List.of("无","前后（Z）","左右（X）").get(mirrors.indexOf(mirror)),x+16+(w-28)/2,y+130,(w-28)/2,20,HubButton.Variant.SECONDARY,()->{mirror=mirrors.get((mirrors.indexOf(mirror)+1)%3);shell.rebuildPreservingFocus();});
        shell.button("取消",x+12,y+h-28,76,20,HubButton.Variant.GHOST,shell::closeModal);
        shell.button("创建并检查",x+w-116,y+h-28,104,20,HubButton.Variant.PRIMARY,()->{
            try{
                var xyz=origin.strip().split("[，,\\s]+");if(xyz.length!=3)throw new IllegalArgumentException("世界原点需要 X、Y、Z 三个整数");
                BuildProjects.createMap(name,java.nio.file.Path.of(source.strip()),Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]),rotation,mirror);
                shell.closeModal();BuildProjects.prepareCheck();shell.showMessage("正在校验地图画高度场与首段备料",false);
            }catch(Exception e){error=FlightClient.message(e);shell.rebuildPreservingFocus();}
        });
    }
    private static String clipName(String raw){return raw==null?"":raw.substring(0,Math.min(48,raw.length()));}
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        var font=net.minecraft.client.Minecraft.getInstance().font;
        y+=25;h-=25;
        if(map){
            HubTheme.text(g,font,"地图画源文件",x+12,y+7,w-24,HubTheme.TEXT);
            HubTheme.text(g,font,"投影原点（世界坐标）",x+12,y+47,w-24,HubTheme.TEXT);
            HubTheme.text(g,font,"建筑名称",x+12,y+87,w-24,HubTheme.TEXT);
            if(!error.isEmpty())HubTheme.text(g,font,error,x+12,y+h-44,w-24,HubTheme.DANGER);return;
        }
        var placements=BuildProjects.placements();
        if(placements.isEmpty()){
            HubTheme.panel(g,x+12,y+10,w-24,Math.max(110,h-54),HubTheme.CARD,HubTheme.BORDER);
            HubTheme.text(g,font,"尚未检测到已放置的投影",x+24,y+22,w-48,HubTheme.WARN);
            HubTheme.text(g,font,"请先用 Litematica 把想建造的原理图摆到世界中：",x+24,y+38,w-48,HubTheme.MUTED);
            String[][] steps={
                {"1","按 M 打开 Litematica 菜单，加载本地 .litematic 原理图文件"},
                {"2","勾选“创建放置”并将投影移动到目标建造位置"},
                {"3","回到此窗口，点击右下角“重新检测投影”即可一键创建"}
            };
            int at=y+60;
            for(var step:steps){
                HubTheme.badge(g,font,step[0],x+24,at-1,HubTheme.ACCENT_BG,HubTheme.ACCENT_BORDER,HubTheme.ACCENT);
                for(var line:font.split(Component.literal(step[1]),Math.max(60,w-72))){
                    if(at>y+h-56)break;
                    g.text(font,line,x+46,at+1,HubTheme.TEXT);
                    at+=13;
                }
                at+=8;
            }
            return;
        }
        HubTheme.text(g,font,"第 1 步：选择已放置投影（共 "+placements.size()+" 个）",x+12,y+10,w-90,HubTheme.TEXT);
        g.fill(x+12,y+h-88,x+w-12,y+h-87,HubTheme.BORDER_SUBTLE);
        HubTheme.text(g,font,"第 2 步：建筑名称（可直接沿用投影名）",x+12,y+h-81,w-24,HubTheme.MUTED);
        if(!error.isEmpty())HubTheme.text(g,font,error,x+12,y+h-43,w-24,HubTheme.DANGER);
    }
}
