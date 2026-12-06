package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import java.util.*;

/** One primary next action shared by the dashboard and its resume shortcut. */
public final class BuildWorkflow {
    public enum Action {CREATE,CHECK,SHOW_CHECK,MATERIALS,START,RESUME,RECONCILE,REPAIR}
    public record Next(Action action,String label,String hint,boolean enabled){}
    private BuildWorkflow(){}
    public static Next next(String phase,boolean pending,JsonObject check,boolean current,boolean checking,boolean materialBusy,boolean materialPending,List<String> blockers){
        String primary=phase.equals("ready")||phase.isEmpty()?"开始建造":"继续建造";
        if(phase.isEmpty())return new Next(Action.CREATE,primary,"第1步：选择已放置的投影并命名，创建后进入检测清单。",true);
        if(checking)return new Next(Action.SHOW_CHECK,primary,"正在准备；可直接查看条件与材料，关闭页面不会取消。",false);
        if(materialBusy||materialPending)return new Next(Action.MATERIALS,primary,materialPending?"先核对原合成任务，再继续施工，避免重复下单。":"等待建材合成与库存核对完成，请查看任务区。",false);
        if(pending)return new Next(Action.RECONCILE,primary,blockers.isEmpty()?"回原乐魂背顶核对实物和原订单；核对前不移动、不打印。":blockers.getFirst(),blockers.isEmpty());
        boolean passed=current&&check.has("canPrepare")&&check.get("canPrepare").getAsBoolean();
        if(phase.equals("complete")){
            if(passed&&HubCloudApi.number(check,"remaining",0)>0&&blockers.isEmpty())return new Next(Action.REPAIR,"修补检测到的缺块","检测发现缺块；点击后重新核料、补货并修补。",true);
            return new Next(Action.CHECK,"重新复核建筑","建筑已完成。复核只检测；发现缺块后由你选择是否修补。",true);
        }
        if(!blockers.isEmpty())return new Next(Action.CHECK,primary,"先查看检测清单并处理："+blockers.getFirst(),true);
        if(phase.equals("ready")&&!passed)return new Next(Action.CHECK,primary,"第2步：逐项核对开工条件；检测通过后，再点击开始建造。",true);
        if(phase.equals("shelved")&&!passed)return new Next(Action.CHECK,primary,"建筑已搁置；先重新检测，再确认继续建造。",true);
        if(phase.equals("ready"))return new Next(Action.START,"开始建造","第3步：开工后自动核料、按需合成、背顶补货，再逐层打印。",true);
        return new Next(Action.RESUME,"继续建造","先核对当前现场和装备；从未完成部分继续，Esc 随时暂停。",true);
    }
}
