package dev.cloudflight;

import dev.cloudflight.building.BuildFeedback;

public final class BuildFeedbackTest {
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    public static void main(String[] args){
        check(BuildFeedback.progress(-1,0).contains("核算"),"incomplete scan showed misleading 100% progress");
        check(BuildFeedback.progress(1000,744).contains("256/1000")&&BuildFeedback.progress(1000,744).contains("25.6%"),"HUD progress did not include already present and newly confirmed blocks");
        check(BuildFeedback.progress(1000,0).contains("100.0%")&&BuildFeedback.progress(0,0).contains("100.0%"),"completed or empty projection did not show complete progress");
        check(BuildFeedback.progress(1000,1001).contains("0/1000")&&BuildFeedback.progress(1000,-1).contains("1000/1000"),"HUD progress exceeded valid bounds during rescan");
        var pause=BuildFeedback.stopped("cruise","沿本层路线连续打印","玩家按 Esc 退出自动搭建",140,false);
        check(pause.advice().manual() && !pause.advice().title().contains("失败"),"manual pause was presented as a failure");
        for(String reason:java.util.List.of("已完成本轮 1 个分块（单区暂停 · 当前层 Y64），下次继续将进入下一分块",
                "已完成本轮 4 个分块（当前层 Y65），已按分块限额自动暂停")){
            var planned=BuildFeedback.describe("choose",reason,false);
            check(planned.manual()&&planned.title().equals("本轮分块已完成")&&planned.next().contains("从下一分块"),"quota stop presented as a major failure");
            check(!BuildFeedback.describe("choose",reason,true).manual(),"planned pause masked an unresolved original order");
        }
        var lost=BuildFeedback.stopped("supply","等待机器人交货","客户端连接变化",140,true);
        check(lost.advice().title().contains("连接") && lost.advice().next().contains("勿重复下单") && lost.pendingOrder(),"disconnect lost original-order guidance");
        check(lost.phase().equals("supply") && lost.step().equals("等待机器人交货") && lost.layer()==140,"stop context was flattened into paused");
        var box=BuildFeedback.describe("unpack","潜影盒窗口内容与源盒记录不符，保留窗口供核对",false);
        check(box.title().contains("物品操作") && !box.title().contains("记录无法读写"),"box metadata mismatch was mistaken for disk failure");
        var cloud=BuildFeedback.describe("supply","机器人潜影盒容器确认超时",true);
        check(cloud.title().contains("云仓") && !cloud.next().contains("关闭容器"),"bot window error instructed player to alter their inventory");
        var route=BuildFeedback.describe("cruise","乐魂前方通道被方块遮挡",false);
        check(route.next().contains("通道") && !route.next().contains("挽具"),"path obstruction was mistaken for missing equipment");
        var blockedZone=BuildFeedback.describe("zone_transit","区间通道在 (34, 64, 29) 被已建方块阻挡",false);
        var unloadedZone=BuildFeedback.describe("zone_transit","等待分区 1,0 区块加载超时",true);
        check(BuildFeedback.phaseName("zone_transit").equals("分区转场") && blockedZone.title().equals("分区转场通道受阻")
            && blockedZone.next().contains("坐标") && unloadedZone.title().contains("等待区块超时") && unloadedZone.next().contains("勿重复下单"),"lost zone failure cause or next step");
        check(BuildFeedback.describe("scan","施工记录写入失败 disk full",false).next().contains("磁盘空间"),"disk failure has no actionable advice");
        var raw="操作失败：withdrawing minecraft:spruce_planks";
        var failed=BuildFeedback.stopped("supply","等待送货",raw,85,true);
        check(failed.reason().equals(raw) && failed.advice().title().contains("云仓"),"original bot error was hidden or mistranslated as crafting");
        var row=new com.google.gson.JsonObject();failed.addFailureDetails(row);
        check(row.get("failureReason").getAsString().equals(raw)&&row.get("failureStep").getAsString().equals("背顶补货 · 等待送货")&&row.get("failureAt").getAsString().equals(failed.at()),"QQ heartbeat lost the source reason, original phase or incident time");
        var cleanup=failed.withCleanup(java.util.List.of("恢复打印设置：restore failed"));
        check(cleanup.reason().equals(raw) && cleanup.cleanupFailures().size()==1,"cleanup failure overwrote original failure");
        check(BuildFeedback.stopped("scan","检查\n现场","x".repeat(9000),66,false).reason().length()<=8192,"unbounded message enters persistent index");
        System.out.println("Passed actionable feedback for manual pause, pending disconnect, bot/player window distinction, route, disk and original-error preservation");
    }
}
