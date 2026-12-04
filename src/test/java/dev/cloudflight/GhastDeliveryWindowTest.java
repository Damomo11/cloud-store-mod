package dev.cloudflight;
import dev.cloudflight.building.GhastDeliveryWindow;
public final class GhastDeliveryWindowTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    public static void main(String[] args){
        var w=new GhastDeliveryWindow();w.inventory(1000,false,false);w.notice(120000);w.task(120100,false);
        check(!w.settled(120200),"long-running order must not consume the post-delivery grace window");
        w.inventory(122000,false,true);check(!w.settled(125000),"partial pickup must restart the grace window");check(w.settled(127000),"settled explicit partial delivery should become reconcilable");
        w.inventory(128000,true,true);check(!w.fullStable(128999)&&w.fullStable(129000),"full receipt requires one second of real inventory stability");
        w.task(129000,true);check(!w.settled(160000)&&!w.unconfirmedTooLong(160000),"an active batch must never close as a partial receipt");
        w.reset();w.task(160000,false);check(!w.unconfirmedTooLong(189999)&&w.unconfirmedTooLong(190000),"unknown delivery must retain a bounded observation period before reporting");
        check(HubDeliveryReply.kind("椰汁橙 取货完成：1种物品，共64个。")==HubDeliveryReply.Kind.SENT,"custom-warehouse completion format not matched");
        check(HubDeliveryReply.kind("石头 仓库实际库存不足，少取 32 个；只扣除实际交付数量。")==HubDeliveryReply.Kind.PARTIAL,"backend partial format not matched");
        check(HubDeliveryReply.kind("石头 机器人背包已满，少取 32 个；仓库有货未扣库存，可稍后单独再取。")==HubDeliveryReply.Kind.PARTIAL,"bot capacity must not imply missing physical stock");
        check(HubDeliveryReply.kind("账本有库存，但按本地木桶记录没有取出：石头。已就地核对各木桶并重试仍未取到")==HubDeliveryReply.Kind.UNAVAILABLE,"zero-withdraw result not recognized");
        check(HubDeliveryReply.kind("任务已提交，将从仓库取出 1 种物品")==HubDeliveryReply.Kind.OTHER,"acceptance is not delivery");
        System.out.println("Passed delayed pickup, progress reset, full inventory stability, active batch, unknown delivery and actual bot receipt forms");
    }
}
