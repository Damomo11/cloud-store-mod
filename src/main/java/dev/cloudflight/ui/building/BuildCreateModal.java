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

/** Choose a placement first; naming is a separate step in the same shell. */
public final class BuildCreateModal implements ModalDialog {
    private SchematicPlacement choice;
    private String name="",error="";
    private int page;
    private boolean naming;
    @Override public String title(){return naming?"创建建筑 · 命名":"创建建筑 · 选择已放置投影";}
    @Override public int preferredWidth(){return 480;}
    @Override public int preferredHeight(){return 330;}
    @Override public void init(HubShellScreen shell,int x,int y,int w,int h){
        if(naming){
            shell.editBox("建筑名称","建筑名称（可留空）",name,x+12,y+44,w-24,20,48,text->name=text);
            shell.button("返回选择",x+12,y+h-28,90,20,HubButton.Variant.GHOST,()->{naming=false;error="";shell.rebuildPreservingFocus();});
            shell.button("创建并检测",x+w-104,y+h-28,92,20,HubButton.Variant.PRIMARY,()->{
                try{
                    var project=BuildProjects.create(name,choice);shell.closeModal();
                    try{BuildProjects.beginCheck();shell.openModal(new BuildInfoModal(project.id(),BuildInfoModal.Mode.CHECK));shell.showMessage("建筑已创建；请查看检测清单，通过后再确认开始建造",false);}
                    catch(Exception e){shell.showMessage("建筑已创建，检测未开始 · "+FlightClient.message(e)+"；请点击顶部开始建造重试",true);}
                }catch(Exception e){error=FlightClient.message(e);}
            });
        }else{
            var placements=BuildProjects.placements();int rows=Math.max(1,(h-60)/34);page=Math.clamp(page,0,Math.max(0,(placements.size()-1)/rows));
            for(int i=0;i<rows && page*rows+i<placements.size();i++){
                var item=placements.get(page*rows+i);String label=item.getName()+(item.isEnabled()?"":" · 已关闭");
                var button=shell.button(label,x+12,y+8+i*34,w-24,26,HubButton.Variant.SECONDARY,()->{
                    choice=item;name=item.getName().substring(0,Math.min(48,item.getName().length()));naming=true;error="";shell.rebuildPreservingFocus();
                });button.tooltip("原点 "+item.getOrigin().toShortString()+"\n"+item.getSchematicFile()+"\n选择后进入命名页，工程会保存独立投影副本");
            }
            var prev=shell.button("上一页",x+12,y+h-28,70,20,HubButton.Variant.GHOST,()->{page--;shell.rebuildPreservingFocus();});prev.active=page>0;
            var next=shell.button("下一页",x+w-82,y+h-28,70,20,HubButton.Variant.GHOST,()->{page++;shell.rebuildPreservingFocus();});next.active=(page+1)*rows<placements.size();
        }
    }
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        var font=net.minecraft.client.Minecraft.getInstance().font;
        if(naming){HubTheme.text(g,font,"绑定投影 · "+choice.getName(),x+12,y+9,w-24,HubTheme.TEXT);HubTheme.text(g,font,"原点 · "+choice.getOrigin().toShortString(),x+12,y+25,w-24,HubTheme.MUTED);}
        else if(BuildProjects.placements().isEmpty()){
            int at=y+10;for(var line:font.split(Component.literal("还没有已放置的投影。请先用 Litematica 载入、摆好投影，再回来创建建筑。"),w-24)){g.text(font,line,x+12,at,HubTheme.WARN);at+=13;}
        }
        if(!error.isEmpty()){int at=naming?y+76:y+h-48;for(var line:font.split(Component.literal(error),w-24)){if(at>y+h-43)break;g.text(font,line,x+12,at,HubTheme.WARN);at+=13;}}
    }
}
