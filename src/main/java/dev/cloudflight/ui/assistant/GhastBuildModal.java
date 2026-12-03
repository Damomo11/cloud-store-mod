package dev.cloudflight.ui.assistant;

import dev.cloudflight.building.GhastEquipment;
import dev.cloudflight.building.GhastProjectionPlan;
import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import java.util.ArrayList;
import java.util.List;

public final class GhastBuildModal implements ModalDialog {
    private GhastProjectionPlan plan;
    private GhastEquipment equipment=GhastEquipment.read(Minecraft.getInstance().player);
    private String error="";
    private int offset, visible=1;

    public GhastBuildModal() { refresh(); }
    @Override public String title() { return "自动建造 · 乐魂施工规划"; }
    @Override public int preferredWidth() { return 430; }
    @Override public int preferredHeight() { return 248; }

    private void refresh() {
        offset=0;
        error="";
        try { plan=new GhastProjectionPlan(); }
        catch (IllegalStateException e) { error=e.getMessage(); plan=null; }
    }

    @Override public void init(HubShellScreen shell,int x,int y,int w,int h) {
        visible=Math.max(1,(h-31)/13);
        shell.button("重新核算", x+10, y+h-24, 65, 18, HubButton.Variant.PRIMARY, this::refresh);
        shell.button(GhastBuilder.active()?"暂停施工":"开始 / 继续", x+82, y+h-24, 83, 18, HubButton.Variant.PRIMARY, () -> {
            try {
                if(GhastBuilder.active())GhastBuilder.pause("玩家在面板暂停");
                else GhastBuilder.start();
            } catch(Exception e) { error=dev.cloudflight.FlightClient.message(e); }
        });
        shell.button("关闭", x+w-60, y+h-24, 50, 18, HubButton.Variant.GHOST, shell::closeModal);
    }

    @Override public void tick() {
        equipment=GhastEquipment.read(Minecraft.getInstance().player);
        if(plan!=null && !plan.done()) {
            try { plan.tick(); }
            catch (RuntimeException e) { error="核算中断 · "+e.getMessage(); plan=null; }
        }
    }

    public List<String> lines() {
        List<String> rows=new ArrayList<>();
        rows.add("施工 · "+GhastBuilder.status());
        if(!error.isEmpty())rows.add(error);
        rows.add("角色 · "+equipment.pose());
        rows.add("安宁与稚形 III 挽具 · "+(equipment.harness()?"通过":"待确认")
            +"    延展 IV 胸甲或鞘翅 · "+(equipment.chest()?"通过":"待确认"));
        rows.add("补货姿势 · "+(equipment.onBack()?"位于乐魂背顶":"须下鞍站在乐魂背顶"));
        if(plan==null) rows.add(error);
        else {
            rows.add("投影 · "+plan.name());
            rows.add(plan.progress());
            if(plan.done()) {
                rows.add(plan.omissions());
                rows.addAll(plan.route().lines().toList());
                rows.add("单次散装补货预估（保留 2 个空槽）");
                rows.addAll(plan.batch());
            }
        }
        return List.copyOf(rows);
    }

    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float delta,int x,int y,int w,int h) {
        var rows=lines();
        offset=Math.clamp(offset,0,Math.max(0,rows.size()-visible));
        var font=Minecraft.getInstance().font;
        for(int i=0;i<visible && offset+i<rows.size();i++)
            HubTheme.text(g,font,rows.get(offset+i),x+10,y+5+i*13,w-20,HubTheme.TEXT);
        if(rows.size()>visible) HubTheme.textCenter(g,font,"滚轮查看更多",x+w/2,y+h-18,HubTheme.MUTED);
    }

    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        if(dy==0) return false;
        int next=Math.clamp(offset+(dy>0?-2:2),0,Math.max(0,lines().size()-visible));
        if(next==offset) return false;
        offset=next;
        return true;
    }
}
