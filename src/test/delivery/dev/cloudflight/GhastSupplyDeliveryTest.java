package dev.cloudflight;
import dev.cloudflight.building.*;import net.minecraft.SharedConstants;import net.minecraft.server.Bootstrap;import net.minecraft.world.item.*;import java.util.*;
public final class GhastSupplyDeliveryTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    static void set(Object o,String field,Object value)throws Exception{var f=o.getClass().getDeclaredField(field);f.setAccessible(true);f.set(o,value);}
    static Object get(Object o,String field)throws Exception{var f=o.getClass().getDeclaredField(field);f.setAccessible(true);return f.get(o);}
    static GhastSupply start()throws Exception{
        var cloud=FlightClient.instance().cloud;cloud.active=false;cloud.busyFlag=false;cloud.requests=cloud.posts=0;GhastInventory.have=Map.of();GhastBuilder.events.clear();
        var s=new GhastSupply(Map.of(Items.STONE,64L),false);set(s,"stage","receive");set(s,"submitted",true);set(s,"delivery",true);set(s,"started",System.currentTimeMillis()-120000);set(s,"before",Map.of(Items.STONE,0L));set(s,"receiptBot","XMCBot01");((Map<Item,Long>)get(s,"expected")).put(Items.STONE,64L);return s;
    }
    static void stableFull(GhastSupply s)throws Exception{set(get(s,"deliveryWindow"),"fullAt",System.currentTimeMillis()-1100);set(s,"next",System.currentTimeMillis()+15000);s.tick();}
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();var cloud=FlightClient.instance().cloud;
        var delayed=start();delayed.message("[XMCBot01 ➥ Fixture] 椰汁橙 取货完成：1种物品，共64个。");delayed.tick();check(delayed.pending()&&!delayed.ready(),"completion message acknowledged items before pickup");
        var window=get(delayed,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-2000);set(window,"noticeAt",System.currentTimeMillis()-2000);set(window,"changeAt",System.currentTimeMillis()-2000);GhastInventory.have=Map.of(Items.STONE,64L);delayed.tick();check(delayed.pending(),"new pickup did not observe stability");stableFull(delayed);check(delayed.ready()&&!delayed.pending()&&cloud.posts==0,"actual full pickup did not wake the 15-second wait safely");
        var noReceipt=start();noReceipt.tick();window=get(noReceipt,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-6000);set(window,"changeAt",System.currentTimeMillis()-6000);set(noReceipt,"next",0L);noReceipt.tick();check(noReceipt.pending(),"idle alone closed an old order");
        set(window,"idleAt",System.currentTimeMillis()-31000);set(window,"changeAt",System.currentTimeMillis()-31000);set(noReceipt,"next",0L);noReceipt.tick();check(noReceipt.pending()&&cloud.posts==0,"unknown delivery was resubmitted");try{noReceipt.tick();throw new AssertionError("unconfirmed order did not report a bounded failure");}catch(IllegalStateException expected){check(expected.getMessage().contains("原单已保留"),"failure lost original-order advice");}
        var partial=start();partial.message("[XMCBot01 ➥ Fixture] 石头 仓库实际库存不足，少取 32 个；只扣除实际交付数量。");GhastInventory.have=Map.of(Items.STONE,32L);partial.tick();window=get(partial,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-6000);set(window,"noticeAt",System.currentTimeMillis()-6000);set(window,"changeAt",System.currentTimeMillis()-2000);set(partial,"next",0L);partial.tick();check(partial.pending()&&cloud.posts==0,"recent partial pickup closed before grace expired");
        GhastInventory.have=Map.of(Items.STONE,64L);partial.tick();stableFull(partial);check(partial.ready(),"remaining delayed items were not accepted");
        var busy=start();cloud.busyFlag=true;GhastInventory.have=Map.of(Items.STONE,64L);busy.tick();check((long)get(busy,"receivedAt")>0&&GhastBuilder.events.contains("delivery_materials_observed"),"busy HTTP hid actual pickup observation");cloud.busyFlag=false;stableFull(busy);check(busy.ready(),"pickup after busy request did not complete");
        var original=start();original.message("[XMCBot01 ➥ Fixture] 椰汁橙 取货完成：1种物品，共64个。");var saved=original.checkpoint();var recovered=GhastSupply.recover(saved);recovered.tick();check(recovered.pending()&&!recovered.ready()&&cloud.posts==0,"reconnect reused stale elapsed time to close an uncollected order");
        var inventory=new com.google.gson.JsonObject();var rows=new com.google.gson.JsonArray();inventory.add("items",rows);
        var empty=new com.google.gson.JsonObject();empty.addProperty("itemId","minecraft:shulker_box");empty.addProperty("itemKey","minecraft:shulker_box|"+"a".repeat(40));empty.addProperty("available",2);empty.addProperty("nbtJson","null");empty.addProperty("metaJson","{\"metadata\":0,\"components\":[]}");empty.add("shulkerContents",new com.google.gson.JsonArray());rows.add(empty);
        var named=empty.deepCopy();named.addProperty("itemKey","minecraft:shulker_box|"+"b".repeat(40));named.addProperty("metaJson","{\"components\":[{\"type\":\"custom_name\",\"data\":\"纪念盒\"}]}");rows.add(named);
        var filled=empty.deepCopy();filled.addProperty("itemKey","minecraft:shulker_box|"+"c".repeat(40));filled.getAsJsonArray("shulkerContents").add(new com.google.gson.JsonObject());rows.add(filled);
        cloud.offlineInventory=inventory;cloud.mutations=0;GhastBuilder.allowNewIntent=true;GhastBuilder.persisted=0;GhastInventory.have=Map.of();var boxes=GhastSupply.emptyBoxes(2);boxes.tick();boxes.tick();boxes.tick();
        check(boxes.pending()&&cloud.mutations==1&&GhastBuilder.persisted==1&&!boxes.ready(),"empty-box request bypassed durable original order");
        boxes.message("[XMCBot01 ➥ Fixture] 椰汁橙 取货完成：1种物品，共2个。");check(!boxes.ready(),"empty boxes trusted receipt before pickup");
        GhastInventory.have=Map.of(Items.SHULKER_BOX,2L);boxes.tick();stableFull(boxes);check(boxes.ready()&&!boxes.pending(),"empty-box pickup was not reconciled");
        cloud.quoteShortage=true;var changed=GhastSupply.emptyBoxes(2);changed.tick();changed.tick();check(changed.ready()&&!changed.pending()&&cloud.mutations==1,"optional empty-box shortage submitted or broke construction fallback");
        cloud.quoteShortage=false;cloud.offlineInventory=new com.google.gson.JsonObject();var unavailable=GhastSupply.emptyBoxes(2);unavailable.tick();check(unavailable.ready()&&!unavailable.pending()&&cloud.mutations==1,"unavailable empty box did not fall back safely");
        System.out.println("Passed actual GhastSupply with offline transport: completion-before-pickup, 15s timer wakeup, busy HTTP, partial pickup grace, unknown delivery retention reconnect and empty-box receipt; original receipt tests submit no orders, empty-box tests use an explicit offline intent");
    }
}
