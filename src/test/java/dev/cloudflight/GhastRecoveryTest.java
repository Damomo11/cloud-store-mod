package dev.cloudflight;

import dev.cloudflight.building.GhastRecovery;

public final class GhastRecoveryTest {
    public static void main(String[] args) {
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
