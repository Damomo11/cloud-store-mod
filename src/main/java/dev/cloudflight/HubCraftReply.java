package dev.cloudflight;

import java.util.*;
import java.util.regex.Pattern;

/** Interpret only private replies from the configured/assigned bot, never public player chat. */
public final class HubCraftReply {
    public enum Kind {OTHER,SUCCESS,FAILED,RECOVERY;
        public boolean error(){return this==FAILED||this==RECOVERY;}
    }
    public record Notice(long sequence,String at,String item,String owner,Kind kind,String message) {}
    private HubCraftReply() {}
    private static final Pattern RESULT=Pattern.compile("^(?:合成完成|合成失败|机器人已恢复并继续完成原合成订单)[：:]\\s*(.+?)\\s*×\\s*([0-9]+)");
    /** An older group can report completion after the next command has been sent. */
    public static boolean matchesOrder(String reply,String item,String name,long amount){
        var result=RESULT.matcher(reply);
        if(!result.find())return true;
        if(!result.group(2).equals(Long.toString(amount)))return false;
        String label=result.group(1).strip();
        if(label.equals(item)||label.equals(item.replaceFirst("^minecraft:","")))return true;
        if(label.startsWith("minecraft:"))return false;
        return name.isBlank()||name.equals(item)||label.equals(name);
    }
    public static boolean itemFailure(String reply){
        return kind(reply)==Kind.FAILED&&(reply.startsWith("仓库内原料不足")||reply.startsWith("无法合成")||
            reply.startsWith("合成失败：")||reply.startsWith("操作失败：")&&
            (reply.contains("保险槽位")||reply.contains("原料不足")||reply.contains("配方不可达")||reply.contains("合成过程中")&&reply.contains("超出额度")));
    }
    public static String trustedMessage(String raw,String player,Collection<String> bots){
        if(!player.matches("[A-Za-z0-9_]{3,16}"))return "";
        String senders=bots.stream().filter(b->b.matches("[A-Za-z0-9_]{3,16}")).distinct().map(Pattern::quote).collect(java.util.stream.Collectors.joining("|"));
        if(senders.isEmpty())return "";
        var match=Pattern.compile("^(?:\\[\\d{2}:\\d{2}:\\d{2}\\]\\s*)?(?:\\[私聊\\]\\s*)?\\[(?:"+senders+")\\s*➥\\s*"+Pattern.quote(player)+"\\]\\s+(.+)$",Pattern.CASE_INSENSITIVE).matcher(raw);
        return match.matches()?match.group(1):"";
    }
    public static Kind kind(String reply){
        if(reply.startsWith("合成指令发送结果不明确：")||reply.contains("自动恢复未完成")||reply.contains("自动合成恢复失败")||reply.contains("未恢复的合成任务")||reply.contains("恢复记录仍保留")||reply.contains("本轮停止并进入恢复对账")&&!reply.contains("实物恢复和对账已完成")||reply.contains("原合成订单尚未完成安全恢复")||reply.contains("合成仍在结束或等待恢复")||reply.contains("合成物品保留在机器人背包")||reply.contains("!合成恢复")&&(reply.contains("失败")||reply.contains("请先执行")||reply.contains("等待恢复")))return Kind.RECOVERY;
        if(reply.startsWith("合成完成：")||reply.startsWith("机器人已恢复并继续完成原合成订单：")||reply.startsWith("仓库里已有足够"))return Kind.SUCCESS;
        if(reply.startsWith("合成未提交：")||reply.startsWith("无法合成")||reply.startsWith("仓库内原料不足")||reply.startsWith("合成功能未启用")||reply.startsWith("操作失败：")||reply.startsWith("合成失败")||reply.startsWith("合成请求失败")||reply.startsWith("合成执行失败")||reply.startsWith("格式：!合成")||reply.startsWith("数量必须是")||reply.matches("^(?:barrel|chest)@-?\\d+,-?\\d+,-?\\d+\\s+失败.*"))return Kind.FAILED;
        return Kind.OTHER;
    }
    public static String advice(Kind kind){return kind==Kind.RECOVERY?"原合成需要恢复和对账；请先处理机器人恢复，再查询核对原单，勿重复合成。":"请查看机器人报错并核对库存后重试。";}
}
