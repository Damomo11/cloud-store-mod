package dev.cloudflight.building;

/** Retry only the bot's explicit, reconciled barrel refresh failure, with a fixed limit. */
public final class GhastRecovery {
    private GhastRecovery() {}
    public static boolean retryCraft(String receipt,int retries) {
        return retries>=0 && retries<2 && receipt.startsWith("操作失败")
            && receipt.contains("合成取料目标木桶记录已按稳定重读刷新")
            && receipt.contains("本轮停止并进入恢复对账");
    }
}
