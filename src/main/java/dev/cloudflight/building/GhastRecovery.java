package dev.cloudflight.building;

/** Retry explicit, reconciled transient failures only, with a fixed limit. */
public final class GhastRecovery {
    enum Cause { FLIGHT_BLOCKED, CHUNK_UNLOADED, SEARCH_BUDGET }
    static final class Transient extends IllegalStateException {
        final Cause cause;
        Transient(Cause cause,String message){super(message);this.cause=cause;}
    }
    static final class QueryUnavailable extends IllegalStateException {
        QueryUnavailable(String message){super(message);}
    }
    private GhastRecovery() {}
    public static BuildFaultLevel level(Throwable failure,boolean pendingOrder){
        return !pendingOrder && failure instanceof Transient ? BuildFaultLevel.LOCAL_RECOVER : BuildFaultLevel.FATAL_PAUSE;
    }
    static boolean flight(Throwable failure,int attempts){
        return attempts<3 && failure instanceof Transient t && t.cause==Cause.FLIGHT_BLOCKED;
    }
    public static boolean retryFlight(String reason,int routeRound) {
        return routeRound>=0 && routeRound<3 && ("乐魂前方通道被方块遮挡".equals(reason)
            || reason!=null && reason.startsWith("乐魂飞行工位停滞，目标 "));
    }
    public static boolean retryCraft(String receipt,int retries) {
        return retries>=0 && retries<2 && (receipt.startsWith("操作失败")
            && receipt.contains("合成取料目标木桶记录已按稳定重读刷新")
            && receipt.contains("本轮停止并进入恢复对账")
            && receipt.contains("实物恢复和对账已完成") && !receipt.contains("自动恢复未完成")
            || receipt.equals("操作失败：crafting table window did not open；实物恢复和对账已完成"));
    }
}
