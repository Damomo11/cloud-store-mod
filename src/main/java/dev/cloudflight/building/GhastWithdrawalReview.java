package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import java.util.*;

/** Older bots use needs_review even when the single batch was put back before dispatch. */
final class GhastWithdrawalReview {
    enum Outcome { UNKNOWN, UNTOUCHED, RETURNED }
    private GhastWithdrawalReview(){}

    static Outcome outcome(JsonObject withdrawal){
        var value=withdrawal.get("receipt");
        if(value==null||!value.isJsonObject())return Outcome.UNKNOWN;
        var receipt=value.getAsJsonObject();
        // A combined/partial result must stay on the normal itemized receipt path.
        if(receipt.has("outcome")||receipt.has("delivered")||receipt.has("deposited"))return Outcome.UNKNOWN;
        String reason=HubCloudApi.text(receipt,"message","");
        if(Set.of("货源规划期间库存持续变化，已停止，未取出任何物品。","无法确认取货货源，已停止，未取出任何物品。",
                "取货固定货源已变化，已停止，未取出任何物品。").contains(reason))return Outcome.UNTOUCHED;
        if(reason.equals("取货确认异常，已将本批物品全部回库；固定货源已变化，请重新发起取货。")
                ||reason.startsWith("散装取货确认连续异常，已将本批物品回库并终止任务：")
                ||reason.startsWith("散装取货数量连续异常，已将本批物品回库并终止任务："))return Outcome.RETURNED;
        return Outcome.UNKNOWN;
    }

    /** The return log has no request id. Accept only a unique matching single-batch return. */
    static boolean returned(JsonObject history,String owner,String player,String bot,String at,Map<String,Long> order){
        if(owner.isBlank()||player.isBlank()||bot.isBlank()||at.isBlank()||order.isEmpty())return false;
        boolean matched=false;
        for(var element:HubCloudApi.array(history,"rows")){
            if(!element.isJsonObject())return false;
            var row=element.getAsJsonObject();
            if(!"withdraw_overage_return".equals(HubCloudApi.text(row,"type",""))
                    ||!owner.equals(HubCloudApi.text(row,"playerUuid",""))
                    ||!bot.equalsIgnoreCase(HubCloudApi.text(row,"botName",""))
                    ||!at.equals(HubCloudApi.text(row,"createdAt","")))continue;
            if(matched||!"ok".equals(HubCloudApi.text(row,"status",""))||!row.has("details")||!row.get("details").isJsonObject())return false;
            var details=row.getAsJsonObject("details");
            if(!player.equalsIgnoreCase(HubCloudApi.text(details,"actor",""))||!player.equalsIgnoreCase(HubCloudApi.text(details,"target",""))
                    ||!"1/1".equals(HubCloudApi.text(details,"batch","")))return false;
            var items=HubCloudApi.array(row,"items");
            if(items.isEmpty())return false;
            var left=new HashMap<>(order);
            for(var item:items){
                if(!item.isJsonObject())return false;
                var returned=item.getAsJsonObject();
                String key=HubCloudApi.text(returned,"itemKey","");
                var amount=returned.get("amount");
                if(key.isBlank()||amount==null||!amount.isJsonPrimitive()||!amount.getAsJsonPrimitive().isNumber())return false;
                long count;
                try{count=amount.getAsBigDecimal().longValueExact();}catch(ArithmeticException|NumberFormatException invalid){return false;}
                long requested=left.getOrDefault(key,0L);
                if(count<=0||count>requested)return false;
                left.put(key,requested-count);
            }
            matched=true;
        }
        return matched;
    }
}
