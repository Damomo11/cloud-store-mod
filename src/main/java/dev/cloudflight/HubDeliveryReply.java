package dev.cloudflight;

/** Actual warehouse reply forms from cloud-store service.js; a sent receipt is not pickup proof. */
public final class HubDeliveryReply {
    public enum Kind {OTHER,SENT,PARTIAL,UNAVAILABLE,FAILED}
    private HubDeliveryReply() {}
    public static Kind kind(String reply){
        if(reply.startsWith("账本有库存，但按本地木桶记录没有取出：")||reply.equals("没有可取出的物品。"))return Kind.UNAVAILABLE;
        if(reply.contains("机器人背包已满，少取 ")||reply.contains("仓库实际库存不足，少取 ")||reply.contains("已分批取出部分物品：")||reply.contains("部分物品已送达：")||reply.contains("部分物品仓库实物不足"))return Kind.PARTIAL;
        if(reply.contains("取货完成：")||reply.contains("取货已送达："))return Kind.SENT;
        if(reply.startsWith("操作失败：")||reply.contains("取货失败：")||reply.contains("取货已取消："))return Kind.FAILED;
        return Kind.OTHER;
    }
}
