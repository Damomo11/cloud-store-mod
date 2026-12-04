package dev.cloudflight.building;

/** Retry explicit, reconciled transient failures only, with a fixed limit. */
public final class GhastRecovery {
    private GhastRecovery() {}
    public static boolean retryCraft(String receipt,int retries) {
        return retries>=0 && retries<2 && (receipt.startsWith("操作失败")
            && receipt.contains("合成取料目标木桶记录已按稳定重读刷新")
            && receipt.contains("本轮停止并进入恢复对账")
            && receipt.contains("实物恢复和对账已完成") && !receipt.contains("自动恢复未完成")
            || receipt.equals("操作失败：crafting table window did not open；实物恢复和对账已完成"));
    }
}
