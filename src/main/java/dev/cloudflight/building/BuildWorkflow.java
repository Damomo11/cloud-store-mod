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
        if(phase.isEmpty())return new Next(Action.CREATE,"新建第一个建筑","第 1 步：选择一个已放置的 Litematica 投影来创建建筑工程。",true);
        if(checking)return new Next(Action.SHOW_CHECK,"正在检查中…","正在后台检查现场与材料；关闭面板不会取消。",false);
        if(materialBusy)return new Next(Action.MATERIALS,"云仓合成中…","正在逐项委托云仓合成缺料；可随时停止后续任务。",false);
        if(materialPending)return new Next(Action.MATERIALS,"核对上次合成","上次合成结果待确认；请先核对库存与回执，避免重复下单。",true);
        if(pending)return new Next(Action.RECONCILE,blockers.isEmpty()?"核对原单并继续":"先满足条件再核对原单",blockers.isEmpty()?"在绑定乐魂上核对原单的收货记录和当前背包，结清后按现场缺口继续施工。":blockers.getFirst(),blockers.isEmpty());
        boolean passed=current&&check.has("canPrepare")&&check.get("canPrepare").getAsBoolean();
        if(phase.equals("complete")){
            if(passed&&HubCloudApi.number(check,"remaining",0)>0&&blockers.isEmpty())return new Next(Action.REPAIR,"修补发现的缺块","复核发现剩余缺块；点击后重新核料、补货并修补。",true);
            return new Next(Action.CHECK,"复核是否缺块","建筑已完成。只读复核现场；发现缺块后再由你决定是否修补。",true);
        }
        if(!blockers.isEmpty())return new Next(Action.CHECK,"处理开工条件 ("+blockers.size()+")","先处理未满足项："+blockers.getFirst(),true);
        if(phase.equals("ready")&&!passed)return new Next(Action.CHECK,"检查材料与现场","核对投影现场与云仓库存；全部通过后即可一键开工。",true);
        if(phase.equals("shelved")&&!passed)return new Next(Action.CHECK,"复核后继续建造","建筑已搁置；先重新检查现场与材料，再确认继续施工。",true);
        if(phase.equals("ready"))return new Next(Action.START,"开始自动建造","开工条件已通过；施工时按当前路线补料，用料不足且无法补齐时暂停。",true);
        return new Next(Action.RESUME,"继续自动建造","从未完成部分继续施工；运行时鼠标自由，Esc 暂停后恢复手动操作。",true);
    }
}
