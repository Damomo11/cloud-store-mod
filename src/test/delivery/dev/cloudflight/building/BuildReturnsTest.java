package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.FlightClient;
import java.nio.file.Files;
import java.util.*;
import net.minecraft.world.item.*;

public final class BuildReturnsTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void run(JsonObject quote)throws Exception{
        var clock=BuildTime.clock;
        try{
            BuildProjects.openCraftFixture();
            String scope=BuildProjects.running().scope();
            var file=Files.createTempDirectory("return-settings").resolve("projects.json");
            var settings=new BuildProjectData(file);
            check(settings.autoReturn(scope),"default off");
            settings.autoReturn(scope,false);
            check(!new BuildProjectData(file).autoReturn(scope)&&settings.autoReturn("b".repeat(24)+"/"+UUID.randomUUID()),"setting scope/persistence");
            ledger(scope);window();
            for(boolean combo:new boolean[]{false,true})supply(scope,quote,combo);
        }finally{BuildTime.clock=clock;}
        System.out.println("BUILD_RETURNS_OK settings, baseline, bucket conversions, recovery, collection window, standalone and combined receipts");
    }
    private static void ledger(String scope){
        var ledger=new BuildReturns(scope,"owner-a",Map.of(Items.STONE,5L,Items.BUCKET,2L,Items.WATER_BUCKET,1L));
        ledger.received(Map.of(Items.STONE,6L,Items.WATER_BUCKET,1L,Items.POWDER_SNOW_BUCKET,1L,Items.SHULKER_BOX,1L,Items.IRON_PICKAXE,1L),
            Map.of(Items.STONE,14L,Items.WATER_BUCKET,2L,Items.POWDER_SNOW_BUCKET,1L,Items.BUCKET,2L,Items.SHULKER_BOX,1L,Items.IRON_PICKAXE,1L));
        ledger.used(Items.WATER_BUCKET,1000);
        ledger.observe(Map.of(Items.STONE,13L,Items.WATER_BUCKET,1L,Items.POWDER_SNOW_BUCKET,1L,Items.BUCKET,2L),1100);
        ledger.observe(Map.of(Items.STONE,13L,Items.WATER_BUCKET,1L,Items.POWDER_SNOW_BUCKET,1L,Items.BUCKET,3L),1150);
        ledger.used(Items.POWDER_SNOW_BUCKET,1200);
        Map<Item,Long> after=Map.of(Items.STONE,13L,Items.WATER_BUCKET,1L,Items.BUCKET,4L);
        ledger.observe(after,1250);
        check(ledger.surplus(Set.of(Items.STONE),Map.of(),false).equals(Map.of(Items.BUCKET,2L)),"future material returned");
        check(ledger.surplus(Set.of(),Map.of(Items.STONE,1L),false).equals(Map.of(Items.BUCKET,2L)),"incoming material returned");
        var saved=ledger.save();
        check(BuildReturns.restore(scope,"owner-a",saved,after).surplus(Set.of(),Map.of(),true).equals(Map.of(Items.STONE,5L,Items.BUCKET,2L)),"baseline, conversion or delivery credit lost");
        check(BuildReturns.restore(scope,"owner-a",saved,Map.of(Items.BUCKET,9L)).mergeable().isEmpty(),"changed inventory credited");
        check(BuildReturns.restore(scope,"owner-b",saved,after).mergeable().isEmpty(),"wrong owner credited");
        ledger.used(Items.WATER_BUCKET,1300);
        ledger.observe(Map.of(Items.BUCKET,5L),1400);
        ledger.observe(Map.of(Items.STONE,40L,Items.BUCKET,6L),1500);
        check(ledger.surplus(Set.of(),Map.of(),true).equals(Map.of(Items.BUCKET,2L)),"personal or later pickup credited");
    }
    private static void window(){
        var stack=new ItemStack(Items.BUCKET,6);
        check(BuildReturnTransfer.dropAmount(stack,6)==6&&BuildReturnTransfer.dropAmount(stack,2)==1&&BuildReturnTransfer.dropAmount(stack,0)==0,"mixed personal stack");
        stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Mine"));
        check(BuildReturnTransfer.dropAmount(stack,6)==0,"named stack eligible");
        var transfer=new BuildReturnTransfer(Map.of(Items.BUCKET,2L),false);
        var reply=JsonParser.parseString("""
            {"ownActive":{"type":"deposit","phase":"deposit_collecting","username":"Fixture","targetUsername":"Fixture",
            "returnRequestId":"original","botName":"XMCBot01","returnSlots":2,"collectMs":8000}}
            """).getAsJsonObject();
        transfer.poll(reply,"other","Fixture",100,200);check(!transfer.open(200),"wrong request");
        transfer.poll(reply,"original","other",100,200);check(!transfer.open(200),"wrong recipient");
        transfer.poll(reply,"original","Fixture",100,6000);check(!transfer.open(6000),"stale window");
        transfer.poll(reply,"original","Fixture",100,200);check(transfer.open(200)&&!transfer.open(1400),"freshness");
        var resumed=BuildReturnTransfer.restore(transfer.save());
        resumed.poll(reply,"original","Fixture",100,200);check(!resumed.open(200),"restarted transfer could drop");
        reply.getAsJsonObject("ownActive").addProperty("botName","XMCBot02");
        transfer.poll(reply,"original","Fixture",150,250);check(!transfer.open(250),"bot changed");
        transfer.sent.put(Items.BUCKET,2L);
        var receipt=JsonParser.parseString("{\"deposited\":[{\"itemId\":\"minecraft:bucket\",\"amount\":1}]}").getAsJsonObject();
        check(!transfer.verify(receipt,Map.of(Items.BUCKET,2L),Map.of()).isEmpty(),"partial deposit passed");
    }
    private static void supply(String scope,JsonObject quote,boolean combo)throws Exception{
        long[] now={System.currentTimeMillis()};BuildTime.clock=()->now[0];
        var cloud=FlightClient.instance().cloud;cloud.active=cloud.busyFlag=cloud.deferMe=cloud.invalidMe=false;
        cloud.returnsSupported=true;cloud.directMode=true;cloud.directItem="minecraft:stone";cloud.meFailures=0;
        quote.addProperty("withdrawRequestVersion",1);quote.addProperty("buildReturnVersion",1);
        cloud.offlineQuote=quote;cloud.offlineRequote=null;cloud.trackedStatus="running";
        GhastInventory.have=Map.of(Items.STONE,54L,Items.BUCKET,3L);GhastInventory.boxed=Map.of();GhastInventory.empty=12;
        GhastBuilder.allowNewIntent=true;
        var ledger=new BuildReturns(scope,cloud.owner(),Map.of(Items.STONE,54L,Items.BUCKET,1L));
        var outgoing=Map.of(Items.BUCKET,2L);ledger.received(outgoing,GhastInventory.have);
        int old=cloud.mutations;
        var supply=combo?GhastSupply.direct(Map.of(Items.STONE,128L),false):GhastSupply.deposit(ledger,outgoing);
        if(combo){supply.returns=ledger;supply.transfer=new BuildReturnTransfer(outgoing,false);}
        else{
            var cancelled=GhastSupply.deposit(ledger,outgoing);
            cancelled.tick();BuildProjects.data().autoReturn(scope,false);cancelled.tick();
            check(cancelled.ready()&&old==cloud.mutations&&!ledger.enabled(),"disabled before submission");
            BuildProjects.data().autoReturn(scope,true);
        }
        for(int i=0;i<8&&!supply.pending();i++){supply.tick();now[0]+=500;}
        check(supply.pending()&&cloud.mutations==old+1&&cloud.returnRoute.equals(combo?"/api/action/withdraw-deposit":"/api/action/deposit"),"wrong return route "+supply.status());
        supply.tick();check(supply.pending(),"accepted before receipt");
        supply.transfer.sent.putAll(outgoing);
        GhastInventory.have=Map.of(Items.STONE,combo?128L:54L,Items.BUCKET,1L);
        ledger.observe(GhastInventory.have,now[0]);
        if(!combo)supply=GhastSupply.recover(supply.checkpoint());
        cloud.trackedStatus="delivered";
        var receipt=JsonParser.parseString("{\"delivered\":[],\"deposited\":[{\"itemId\":\"minecraft:bucket\",\"amount\":2}]}").getAsJsonObject();
        if(combo)receipt.getAsJsonArray("delivered").add(JsonParser.parseString("{\"itemId\":\"minecraft:stone\",\"amount\":74}"));
        cloud.statusReceipt=receipt;
        for(int i=0;i<5&&!supply.ready();i++){now[0]+=1200;supply.tick();}
        check(supply.ready()&&!supply.pending()&&supply.returnIssue.isEmpty()&&cloud.mutations==old+1,"replay or false closure "+supply.status());
        check(ledger.surplus(Set.of(),Map.of(),true).equals(combo?Map.of(Items.STONE,74L):Map.of()),"receipt/ledger mismatch");
    }
}
