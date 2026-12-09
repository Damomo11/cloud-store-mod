package dev.cloudflight;

import java.util.*;

public final class HubCraftReplyTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    public static void main(String[] args){
        String error="barrel@-23047,-51,-24782 失败，实际放入 0 个潜影盒。；自动恢复未完成（留待重连或人工执行 !合成恢复）：自动恢复超时（120 秒）";
        String raw="[19:13:11] [XMCBot01 ➥ Muuoa] "+error;
        check(HubCraftReply.trustedMessage(raw,"Muuoa",List.of("XMCBot01")).equals(error),"actual signed-format private reply was dropped");
        for(String prefix:List.of("[私聊] ","[16:17:36] [私聊] "))check(HubCraftReply.trustedMessage(prefix+"[XMCBot01 ➥ Muuoa] "+error,"Muuoa",List.of("XMCBot01")).equals(error),"new private-chat prefix hid a craft reply");
        String partial="橡木栅栏 仓库实际库存不足，少取 63 个；库存已按实物更新，确认缺失另作核对。";
        check(HubDeliveryReply.kind(HubCraftReply.trustedMessage("[16:17:36] [私聊] [XMCBot02 ➥ Muuoa] "+partial,"Muuoa",List.of("XMCBot01","XMCBot02")))==HubDeliveryReply.Kind.PARTIAL,"captured 566/629 receipt was ignored");
        check(HubCraftReply.kind(error)==HubCraftReply.Kind.RECOVERY,"real late barrel failure must preserve recovery state");
        check(HubCraftReply.kind("操作失败：合成取料目标木桶记录已按稳定重读刷新，本轮停止并进入恢复对账。")==HubCraftReply.Kind.RECOVERY,"entering recovery is not a settled failure");
        check(HubCraftReply.kind("合成未提交：云仓连接超时")==HubCraftReply.Kind.FAILED,"pre-dispatch HTTP failure must be visible");
        for(String message:List.of("操作失败："+error,"本机器人存在未恢复的合成任务，请先执行 !合成恢复。","原合成订单尚未完成安全恢复，不能继续执行。","机器人 XMCBot01 启动时自动合成恢复失败：超时；请管理员执行 !合成恢复 核对。"))check(HubCraftReply.kind(message)==HubCraftReply.Kind.RECOVERY,"recovery required was mistaken for safe completion: "+message);
        for(String message:List.of("合成完成：海晶石 ×3290，产物与余料已回云仓并记账。","仓库里已有足够目标物品，无需继续合成。"))check(HubCraftReply.kind(message)==HubCraftReply.Kind.SUCCESS,"success not recognized");
        for(String message:List.of("操作失败：仓库原料取出失败或不足。","无法合成 海晶石：配方不可达","仓库内原料不足，无法合成","barrel@-1,2,-3 失败，实际放入 0 个潜影盒。"))check(HubCraftReply.kind(message)==HubCraftReply.Kind.FAILED,"failure not recognized");
        for(String message:List.of("合成请求已提交：minecraft:dark_prismarine ×3290；开工时重新核对库存。","检测到机器人背包残留物品，正在按归属回仓清理，随后自动开工合成。","XMCBot01 开最近容器同步失败，继续清背包","已为 XMCBot01 排队恢复，等待原机器人上线并结束旧操作"))check(HubCraftReply.kind(message)==HubCraftReply.Kind.OTHER,"in-progress recovery/cleanup was marked terminal");
        for(String message:List.of("[Someone ➥ Muuoa] "+error,"[XMCBot01 ➥ Other] "+error,"玩家 > [XMCBot01 ➥ Muuoa] "+error,"[Muuoa ➦ XMCBot01] !合成 stone 1"))check(HubCraftReply.trustedMessage(message,"Muuoa",List.of("XMCBot01")).isEmpty(),"untrusted or unrelated chat accepted");
        check(HubCraftReply.trustedMessage("[Worker03 ➥ Muuoa] "+error,"Muuoa",List.of("XMCBot01","Worker03")).equals(error),"assigned worker was rejected");
        for(String message:List.of("[私聊] [Someone ➥ Muuoa] "+error,"[私聊] [XMCBot01 ➥ Other] "+error,"[群聊] [XMCBot01 ➥ Muuoa] "+error,"玩家 > [私聊] [XMCBot01 ➥ Muuoa] "+error))check(HubCraftReply.trustedMessage(message,"Muuoa",List.of("XMCBot01")).isEmpty(),"new private-chat prefix bypassed sender or recipient isolation");
        System.out.println("Passed actual late recovery failure, normal terminal replies, progress notices and private sender/recipient isolation");
    }
}
