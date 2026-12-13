package dev.cloudflight.building;

import java.time.Instant;
import java.util.Locale;
import java.util.List;
import java.util.Objects;

/** Runtime progress and stop feedback; never authorizes retries or changes world state. */
public final class BuildFeedback {
    public static String progress(long total,long remaining){
        if(total<0)return "进度 · 正在核算整座建筑";
        long done=total-Math.clamp(remaining,0L,total);
        return String.format(Locale.ROOT,"进度 · 已完成 %d/%d 格（%.1f%%）",done,total,total==0?100:done*100d/total);
    }
    public record Stop(String at,String phase,String step,String reason,int layer,boolean pendingOrder,List<String> cleanupFailures) {
        public Stop {
            Instant.parse(at);Objects.requireNonNull(phase);Objects.requireNonNull(step);Objects.requireNonNull(reason);
            if(phase.length()>128 || step.length()>1024 || reason.length()>8192)throw new IllegalArgumentException("中断记录过长");
            cleanupFailures=cleanupFailures==null?List.of():List.copyOf(cleanupFailures);
        }
        public Advice advice(){return describe(phase,reason,pendingOrder);}
        public void addFailureDetails(com.google.gson.JsonObject row){
            addFailureDetails(row,"");
        }
        void addFailureDetails(com.google.gson.JsonObject row,String location){
            String where=location.isEmpty()?"":location+" · ";
            row.addProperty("failureReason",text(where+reason,480));
            row.addProperty("failureStep",text(where+phaseName(phase)+(step.isBlank()?"":" · "+step),160));
            row.addProperty("failureAt",at);
        }
        public Stop withCleanup(List<String> failures){return new Stop(at,phase,step,reason,layer,pendingOrder,failures);}
    }
    public record Advice(String title,String next,boolean manual) {}
    private BuildFeedback() {}
    public static Stop stopped(String phase,String step,String reason,int layer,boolean pending) {
        return new Stop(Instant.now().toString(),text(phase,128),text(step,1024),text(reason,8192),layer,pending,List.of());
    }
    private static String text(String text,int limit){
        String clean=Objects.requireNonNullElse(text,"").replaceAll("[\\p{Cntrl}]"," ").strip();
        return clean.length()>limit?clean.substring(0,limit-1)+"…":clean;
    }
    private static boolean has(String text,String... words){for(var word:words)if(text.contains(word))return true;return false;}
    static boolean zoneQuotaPause(String reason){return reason.startsWith("已完成本轮 ")&&(reason.contains(" 个分块（")||reason.contains(" 个楼层（"));}
    public static Advice describe(String phase,String reason,boolean pending) {
        String lower=reason.toLowerCase(Locale.ROOT),title,next;boolean manual=false;
        if(!pending&&zoneQuotaPause(reason)){
            boolean layers=reason.contains(" 个楼层（");
            title=layers?"本轮楼层已完成":"本轮分块已完成";
            next=layers?"已保存楼层进度，点击继续自动建造，从下一层开始新一轮。":"已保存分块进度，点击继续自动建造，从下一分块开始新一轮。";manual=true;
        }else if(has(reason,"玩家按","已结束本次任务","客户端退出","交还手动操作")) {
            title="已暂停";next="准备好后，在自动建造页继续所选建筑。";manual=true;
        }else if(has(reason,"区间通道")) {
            title="分区转场通道受阻";next="按报错坐标检查已建方块与乐魂通行空间；清出安全路线后回原工程继续。";
        }else if(has(reason,"等待分区","区块加载超时")) {
            title=phase.equals("zone_transit")||has(reason,"等待分区")?"分区转场等待区块超时":"施工区块加载超时";
            next="回绑定乐魂并确认目标区与相邻区块加载；必要时提高服务器视距，再从原工程继续，不要跳区。";
        }else if(has(reason,"施工记录","工程记录","检查点","工程索引","订单意图记录")) {
            title="施工记录无法读写";next="检查磁盘空间与施工记录目录权限；保留原文件，修复后再继续。";
        }else if(has(lower,"nullpointerexception","cannot invoke","nosuchmethod","classnotfound","linkageerror","exceptionininitializer")) {
            title="插件内部异常";next="保留现场，点击复制诊断反馈；不要靠重复启动或新建工程绕过错误。";
        }else if(has(reason,"连接变化","连接中断") || has(lower,"disconnected","connection reset")) {
            title="服务器连接已中断";next="重新进入原服务器和维度，回到绑定乐魂后继续；会重新核对现场。";
        }else if(has(reason,"受伤","生命值","已消失","需要补充食物")) {
            title="角色或乐魂需要照料";next="先检查角色、乐魂生命值和食物，排除伤害来源；安全后再继续。";
        }else if(phase.equals("unpack") || phase.equals("packing") || !phase.equals("supply") && !phase.equals("preflight") && has(reason,"潜影盒","源盒","光标","槽位","鼠标上的","容器")) {
            title="物品操作尚未确认";next="保留源盒和当前窗口，核对物品后放回鼠标上的物品、关闭容器，再继续。";
        }else if(has(reason,"投影","原理图","子区域")) {
            title="投影需要检查";next=has(reason,"源文件已修改")?"源文件已改变；保留原工程，使用修改后的投影创建新工程。":"在自动建造页选择原工程继续，会恢复已保存的投影位置；检查源文件和已加载区域。";
        }else if(has(reason,"放置","打印","工位","方块","通道")) {
            title="本层施工未能继续";next="检查报错坐标、通道和打印模式；排除原因后继续，将重新核对缺块。";
        }else if(has(reason,"乐魂","驾驶位","挽具","延展","装备被更换")) {
            title="坐骑或装备检查未通过";next="回到绑定乐魂，核对驾驶位、安宁与稚形 III 挽具、延展 IV 胸甲或鞘翅。";
        }else if(has(reason,"云仓","仓库","合成","原单","未结清订单","实物到账","材料不足") || has(lower,"withdrawing","craft","withdraw") || phase.equals("supply") || phase.equals("preflight")) {
            title="材料或云仓处理未完成";next="查看云仓登录、默认仓库、库存与机器人回执；处理下方具体原因后继续。";
        }else {
            title="施工已中断";next="保留现场，复制诊断反馈；处理具体原因后从原工程继续。";
        }
        if(pending)next="原取货单仍保留；先回绑定乐魂背顶核对实收与机器人回执，勿重复下单或更换绑定。 "+next;
        return new Advice(title,next,manual);
    }
    public static String phaseName(String phase){return switch(phase){
        case "idle","start"->"开工检查";case "ready"->"待开工";case "scan"->"扫描现场";case "projection"->"恢复工程投影";case "back"->"站到乐魂背顶";case "preflight"->"核料与合成";
        case "choose"->"规划本层";case "arm"->"回到驾驶位";case "fly","recover_flight"->"移动与避障";case "zone_transit"->"分区转场";
        case "strip"->"地图画条带施工";case "cruise"->"移动打印";case "settle"->"停稳";case "print","confirm"->"打印与放置确认";
        case "supply"->"背顶补货";case "packing"->"整理背包";case "unpack"->"从盒中取料";case "verify","complete"->"整座复核";
        case "paused"->"已暂停";default->phase;
    };}
}
