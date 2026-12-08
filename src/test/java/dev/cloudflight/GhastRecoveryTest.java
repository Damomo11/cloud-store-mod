package dev.cloudflight;

import dev.cloudflight.building.GhastRecovery;

public final class GhastRecoveryTest {
    public static void main(String[] args) {
        for(String reason:new String[]{"乐魂前方通道被方块遮挡","乐魂飞行工位停滞，目标 (12.0, 80.0, -7.0)"}) {
            for(int round:new int[]{0,1,2})if(!GhastRecovery.retryFlight(reason,round))
                throw new AssertionError("transient collision/stall did not enter bounded route recovery: "+reason);
            for(int round:new int[]{-1,3,4,100})if(GhastRecovery.retryFlight(reason,round))
                throw new AssertionError("flight retry limit bypassed");
        }
        for(String reason:new String[]{null,"","玩家打开界面，施工交还手动操作","角色生命值过低","乐魂受伤，已停止施工以免继续受损",
                "延展 IV 装备被更换","客户端连接变化","重新骑乘未获服务端驾驶位确认","绑定乐魂不在已加载范围","乐魂未能停稳，已暂停"})
            if(GhastRecovery.retryFlight(reason,0))throw new AssertionError("safety/user interruption was auto-retried: "+reason);
        String receipt="操作失败：合成取料目标木桶记录已按稳定重读刷新，本轮停止并进入恢复对账。";
        if(GhastRecovery.retryCraft(receipt,0))throw new AssertionError("entering recovery alone does not prove settlement");
        receipt+="；实物恢复和对账已完成";
        if(!GhastRecovery.retryCraft(receipt,0) || !GhastRecovery.retryCraft(receipt,1))
            throw new AssertionError("known reconciliable failure must permit bounded recovery");
        String window="操作失败：crafting table window did not open；实物恢复和对账已完成";
        if(!GhastRecovery.retryCraft(window,0) || !GhastRecovery.retryCraft(window,1) || GhastRecovery.retryCraft(window,2))
            throw new AssertionError("reconciled table retry limit bypassed");
        for(int retry:new int[]{-1,2,3,100})if(GhastRecovery.retryCraft(receipt,retry))
            throw new AssertionError("retry limit bypassed");
        for(String other:new String[]{"", "操作失败：未知错误", "无法合成 minecraft:dark_prismarine：原料不足", "仓库内原料不足",
                "操作失败：合成取料目标木桶记录已按稳定重读刷新", "操作失败：本轮停止并进入恢复对账", "无法合成："+receipt,receipt+"；自动恢复未完成",
                "操作失败：crafting table window did not open", window+"；自动恢复未完成", "操作失败：未知错误；实物恢复和对账已完成"})
            if(GhastRecovery.retryCraft(other,0))throw new AssertionError("unconfirmed failure retried: "+other);
        System.out.println("Passed known-receipt recovery, retry limit and terminal shortage checks");
    }
}
