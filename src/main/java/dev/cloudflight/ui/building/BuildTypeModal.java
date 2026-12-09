package dev.cloudflight.ui.building;

import dev.cloudflight.FlightClient;
import dev.cloudflight.building.*;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class BuildTypeModal implements ModalDialog {
    private final String id;
    private String error="";
    public BuildTypeModal(String id){this.id=id;}
    public String title(){return "建筑类型";}
    public int preferredWidth(){return 390;}
    public int preferredHeight(){return 210;}
    public void init(HubShellScreen shell,int x,int y,int w,int h){
        var p=BuildProjects.data().get(id);
        int half=(w-28)/2;
        for(var type:BuildProjectData.Type.values()){
            var button=shell.button(type.label,x+12+type.ordinal()*(half+4),y+30,half,24,p.type()==type?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                try{BuildProjects.setType(id,type);shell.closeModal();shell.rebuildPreservingFocus();}
                catch(Exception e){error=FlightClient.message(e);shell.rebuildPreservingFocus();}
            });
            button.active=p.type()!=type&&p.journals().isEmpty()&&!p.unresolvedOrder()&&!p.placement().has("localMapFile")&&!GhastBuilder.active();
        }
        shell.button("关闭",x+w-88,y+h-28,76,20,HubButton.Variant.SECONDARY,shell::closeModal);
    }
    public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        var p=BuildProjects.data().get(id);var font=Minecraft.getInstance().font;
        HubTheme.text(g,font,"当前类型 · "+p.type().label,x+12,y+10,w-24,HubTheme.TEXT);
        HubTheme.text(g,font,"普通建筑按层施工；立体地图画沿条带铺色块和玻璃",x+12,y+70,w-24,HubTheme.MUTED);
        HubTheme.text(g,font,"新建工程时可直接选择类型",x+12,y+90,w-24,HubTheme.MUTED);
        if(!p.journals().isEmpty())HubTheme.text(g,font,"已有施工断点，切换类型请新建工程",x+12,y+111,w-24,HubTheme.WARN);
        if(!error.isEmpty())HubTheme.text(g,font,error,x+12,y+h-48,w-24,HubTheme.DANGER);
    }
}
