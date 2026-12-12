package dev.cloudflight.building;

import com.google.gson.JsonObject;
import dev.cloudflight.HubCloudApi;
import dev.cloudflight.compat.MinecraftCompat;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.*;
import net.minecraft.world.entity.player.Player;

/** A short-lived collection window, bound to a specific warehouse request. */
final class BuildReturnTransfer {
    final Map<Item,Long> planned,sent=new LinkedHashMap<>();
    final boolean standalone;
    private String bot="",reason="等待机器人到场";
    private int slots,clicks;
    private long validUntil,nextDrop;
    private boolean sealed;
    BuildReturnTransfer(Map<Item,Long> planned,boolean standalone){
        this.planned=Map.copyOf(planned);this.standalone=standalone;
    }
    JsonObject save(){
        var json=new JsonObject();json.add("planned",BuildReturns.encode(planned));json.add("sent",BuildReturns.encode(sent));
        json.addProperty("standalone",standalone);return json;
    }
    static BuildReturnTransfer restore(JsonObject json){
        var transfer=new BuildReturnTransfer(BuildReturns.decode(json.getAsJsonObject("planned")),HubCloudApi.flag(json,"standalone"));
        transfer.sent.putAll(BuildReturns.decode(json.getAsJsonObject("sent")));
        transfer.seal();return transfer;
    }
    void seal(){sealed=true;validUntil=0;}
    void poll(JsonObject reply,String request,String player,long requested,long now){
        validUntil=0;
        if(sealed||!reply.has("ownActive")||!reply.get("ownActive").isJsonObject())return;
        var row=reply.getAsJsonObject("ownActive");String assigned=HubCloudApi.text(row,"botName","");
        if(!"deposit_collecting".equals(HubCloudApi.text(row,"phase","")) || !"deposit".equals(HubCloudApi.text(row,"type",""))
            || !player.equalsIgnoreCase(HubCloudApi.text(row,"username","")) || !player.equalsIgnoreCase(HubCloudApi.text(row,"targetUsername",""))
            || !request.equals(HubCloudApi.text(row,"returnRequestId","")) || !assigned.matches("[A-Za-z0-9_]{3,16}"))return;
        if(!bot.isEmpty()&&!bot.equals(assigned)){reason="收货机器人变化";seal();return;}
        bot=assigned;slots=(int)Math.clamp(HubCloudApi.number(row,"returnSlots",0),0,36);
        if(slots<=0){reason="仓库额度或机器人背包不足";return;}
        // Charge the whole request round trip and leave time for server-side pickup.
        long remaining=Math.min(10000,HubCloudApi.number(row,"collectMs",0))-(now-requested)-2300;
        if(remaining<=0){reason="收货时间不足";return;}
        validUntil=now+Math.min(remaining,1100);
        reason="未在安全范围内找到指定机器人";
    }
    boolean open(long now){return !sealed&&now<validUntil&&clicks<slots;}
    String activity(){return "自动回存 · 已交 "+sent.values().stream().mapToLong(Long::longValue).sum()+" 件 · "+(bot.isEmpty()?reason:bot+" · 核对入库");}
    static int dropAmount(ItemStack stack,long remaining){
        if(remaining<=0||stack.isEmpty()||!BuildReturns.eligible(stack.getItem())
                ||!ItemStack.isSameItemSameComponents(stack,stack.getItem().getDefaultInstance()))return 0;
        return stack.getCount()<=remaining?stack.getCount():1;
    }
    void tick(BuildReturns ledger,long now){
        if(!open(now)||now<nextDrop||ledger==null||!ledger.enabled())return;
        var mc=Minecraft.getInstance();var player=mc.player;
        if(player==null||mc.gameMode==null||mc.level==null||!GhastBuilder.onBack()||MinecraftCompat.screen(mc)!=null
                || player.containerMenu!=player.inventoryMenu||!player.inventoryMenu.getCarried().isEmpty()||player.isUsingItem()
                || GhastPacketTrace.overflowed())return;
        Player target=null;
        for(var other:mc.level.players()){
            if(other==player||other.isSpectator()||!other.isAlive())continue;
            if(other.getScoreboardName().equalsIgnoreCase(bot)){
                if(target!=null)return;
                target=other;
            }else if(player.distanceToSqr(other)<36){reason="附近有其他玩家";return;}
        }
        if(target==null||player.distanceToSqr(target)>6.25||Math.abs(player.getY()-target.getY())>1.1||!player.hasLineOfSight(target))return;
        var delta=target.position().subtract(player.position());
        float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        float pitch=delta.horizontalDistance()<1?85:45;
        var allowed=ledger.surplus(Set.of(),Map.of(),true);
        for(int i=0;i<36;i++){
            var stack=player.getInventory().getItem(i);if(stack.isEmpty())continue;
            Item item=stack.getItem();long left=Math.min(allowed.getOrDefault(item,0L),planned.getOrDefault(item,0L)-sent.getOrDefault(item,0L));
            int amount=dropAmount(stack,left);if(amount==0)continue;
            if(GhastPacketTrace.pendingInventory(player.inventoryMenu.containerId,i,i))return;
            int slot=GhastInventory.inventorySlot(i),button=amount==stack.getCount()?1:0;
            // Record even an uncertain click before issuing it. Resume only observes the original receipt.
            sent.merge(item,(long)amount,Long::sum);clicks++;
            GhastBuilder.persistIntent();
            if(!openAfterSave(now)){sent.merge(item,-(long)amount,Long::sum);sent.values().removeIf(v->v==0);seal();return;}
            GhastNativePlacement.useAimed(player,yaw,pitch,()->{
                mc.gameMode.handleContainerInput(player.inventoryMenu.containerId,slot,button,ContainerInput.THROW,player);
                return true;
            });
            nextDrop=now+150;return;
        }
    }
    private boolean openAfterSave(long now){return Math.max(now,BuildTime.now())<validUntil;}
    String verify(JsonObject receipt,Map<Item,Long> before,Map<Item,Long> current){
        seal();
        if(sent.isEmpty()){
            String detail=HubCloudApi.text(receipt,"reason","").strip();
            return "未交出余料，物品仍在背包 · "+(detail.isEmpty()?reason:detail);
        }
        var stored=new HashMap<String,Long>();
        for(var value:HubCloudApi.array(receipt,"deposited")){
            var row=value.getAsJsonObject();long n=HubCloudApi.number(row,"amount",0);
            if(n>0)stored.merge(HubCloudApi.text(row,"itemId",""),n,Math::addExact);
        }
        for(var e:sent.entrySet()){
            Item item=e.getKey();String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
            long delta=before.getOrDefault(item,0L)-current.getOrDefault(item,0L);
            if(delta!=e.getValue()||stored.getOrDefault(id,0L).longValue()!=e.getValue().longValue())
                return "回存数量不符 · "+id+" · 交出 "+e.getValue()+"，背包减少 "+delta+"，确认入库 "+stored.getOrDefault(id,0L)+"。已停止回存，请核对原单";
        }
        return "";
    }
}
