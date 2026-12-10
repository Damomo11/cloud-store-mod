package dev.cloudflight.ui.building;

import com.google.gson.*;
import dev.cloudflight.*;
import dev.cloudflight.building.*;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Review the retained order without replacing its baseline or sending another withdrawal. */
public final class BuildDeliveryModal implements ModalDialog {
    private final String id;
    private JsonObject saved;
    private String error="";
    public BuildDeliveryModal(String id){this.id=id;}
    public String title(){return "核对原取货单";}
    public int preferredWidth(){return 520;}
    public int preferredHeight(){return 300;}
    public void init(HubShellScreen shell,int x,int y,int w,int h){
        boolean legacy=false;
        try{saved=BuildProjects.pendingSupply(id);legacy=saved!=null&&BuildProjects.canConfirmPartialSupply(id);}catch(Exception e){error=FlightClient.message(e);}
        shell.button("返回",x+10,y+h-28,50,20,HubButton.Variant.GHOST,shell::closeModal);
        String original=saved==null?"":HubCloudApi.text(saved,"requestId","");
        var query=shell.button("重新查询原单",x+66,y+h-28,96,20,HubButton.Variant.SECONDARY,()->{
            try{
                var current=BuildProjects.pendingSupply(id);
                if(current==null||!original.equals(HubCloudApi.text(current,"requestId","")))throw new IllegalStateException("原取货单已变化，请重新打开原单明细");
                BuildProjects.resume(id);
            }catch(Exception e){error=FlightClient.message(e);}
        });query.active=saved!=null;
        if(legacy){
            String request=HubCloudApi.text(saved,"requestId","");
            var confirm=shell.button("确认原任务已结束并核对",x+w-176,y+h-28,166,20,HubButton.Variant.PRIMARY,()->{
                try{BuildProjects.confirmPartialSupply(id,request);}catch(Exception e){error=FlightClient.message(e);}
            });
            confirm.tooltip("仅在确认机器人原任务已经结束后使用；仍需查询本人任务、等待实物稳定，按实际到账结清原单");
        }
    }
    public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        var lines=new ArrayList<String>();
        if(saved!=null){
            var expected=BuildMaterialPlan.counts(saved.getAsJsonObject("expected"));
            var verified=saved.has("verifiedDelta")?BuildMaterialPlan.counts(saved.getAsJsonObject("verifiedDelta")):Map.<String,Long>of();
            long total=expected.values().stream().mapToLong(Long::longValue).sum(),received=expected.entrySet().stream().mapToLong(e->Math.min(e.getValue(),verified.getOrDefault(e.getKey(),0L))).sum();
            if(HubCloudApi.number(saved,"fullPickupAt",0)>0){
                lines.add("背包曾收齐本单 "+total+" 个物品。结清后按现有背包重新备料。");
            }else{
                lines.add("上次核对时背包实收 "+received+" / "+total+" 个。继续时会核对原单收货记录。");
                var missing=new ArrayList<String>();expected.forEach((item,n)->{long gap=n-verified.getOrDefault(item,0L);if(gap>0)missing.add(BuildMaterialsModal.displayItem(item,item)+" ×"+gap);});
                if(!missing.isEmpty())lines.add("上次核对时缺少 "+String.join("、",missing));
            }
            if(!HubCloudApi.flag(saved,"trackedRequest")){
                lines.add("这笔旧单没有可查询的交付明细。如果机器人已明确结束任务，可点击右下角确认。");
                lines.add("系统仍会查询本人任务并等待实物稳定；按实际到账结清，之后按现场剩余需求备料。");
                lines.add("若原任务仍在运行或实物还在送达，请选择重新查询。确认不会取消机器人任务，也不会重发原单。");
            }else lines.add("重新查询会核对原单交付明细与实际收货数量；无需手动确认。");
        }else lines.add("当前没有可核对的原取货单。");
        if(!error.isEmpty())lines.add("操作未完成："+error);
        int at=y+12;
        for(String line:lines)for(var part:shellFont().split(Component.literal(line),w-24)){
            if(at>y+h-44)return;g.text(shellFont(),part,x+12,at,HubTheme.TEXT);at+=13;
        }
    }
    private net.minecraft.client.gui.Font shellFont(){return net.minecraft.client.Minecraft.getInstance().font;}
}
