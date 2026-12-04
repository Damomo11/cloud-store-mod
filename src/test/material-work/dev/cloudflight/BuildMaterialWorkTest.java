package dev.cloudflight;
import com.google.gson.*;import dev.cloudflight.building.*;import java.nio.file.*;import java.util.*;
public final class BuildMaterialWorkTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static JsonObject json(String text){return JsonParser.parseString(text).getAsJsonObject();}
    static JsonObject quote(int missing){return json("{\"requests\":[{\"itemId\":\"minecraft:stone\",\"amount\":8}],\"allocated\":[{\"itemId\":\"minecraft:stone\",\"amount\":"+(8-missing)+"}],\"shortages\":[{\"itemId\":\"minecraft:stone\",\"missing\":"+missing+"}],\"craft\":[{\"itemId\":\"minecraft:stone\",\"status\":\"planned\",\"amount\":"+missing+",\"ownerUuid\":\"owner-a\",\"plan\":{\"inventoryUses\":[]}}]}");}
    static Path file;
    static BuildMaterialWork start()throws Exception {
        file=Files.createTempDirectory("material-work").resolve("projects.json");BuildProjects.store=new BuildProjectData(file);BuildProjects.project=BuildProjects.store.create("Fixture","a".repeat(24)+"/11111111-1111-4111-8111-111111111111","minecraft:overworld","fixture",json("{}"),"a".repeat(64),"");
        var cloud=FlightClient.instance().cloud;cloud.logged=true;cloud.active=false;cloud.failQuote=false;cloud.changeDuringQuote=false;cloud.commands=0;cloud.pending="";cloud.reply="";cloud.quote=quote(8);GhastInventory.have=Map.of();
        return new BuildMaterialWork(BuildProjects.project,json("{\"owner\":\"owner-a\",\"materials\":{\"minecraft:stone\":8},\"inventoryBaseline\":{}}"),"");
    }
    static void steps(BuildMaterialWork work,int n){for(int i=0;i<n;i++)work.tick();}
    public static void main(String[] args)throws Exception {
        var cloud=FlightClient.instance().cloud;
        var normal=start();steps(normal,2);check(cloud.commands==1&&BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"intent and one command must be present before completion");
        cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);steps(normal,4);check(normal.done()&&cloud.commands==1&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"verified result must close exactly one intent");
        var disconnect=start();steps(disconnect,2);cloud.logged=false;disconnect.tick();check(disconnect.done()&&cloud.commands==1,"disconnect must stop further commands");check(new BuildProjectData(file).action(BuildProjects.project.id()).get("pending").getAsBoolean(),"unknown result must survive restart");steps(disconnect,10);check(cloud.commands==1,"a stopped queue must never replay");
        var shortage=start();steps(shortage,2);cloud.complete("合成完成：石头 ×8");cloud.quote=quote(4);steps(shortage,5);check(shortage.done()&&cloud.commands==1&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"confirmed completion with later shortage must stop without blind retry");
        var failure=start();steps(failure,2);cloud.complete("仓库内原料不足，无法合成");steps(failure,4);check(failure.done()&&cloud.commands==1&&!BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean(),"definite rejection must resolve intent and stop");
        var http=start();cloud.failQuote=true;steps(http,4);check(http.done()&&cloud.commands==0&&BuildProjects.store.action(BuildProjects.project.id()).isEmpty(),"failed preview must not dispatch");
        var lateInventory=start();cloud.changeDuringQuote=true;steps(lateInventory,4);check(lateInventory.done()&&cloud.commands==0,"late inventory changes must invalidate the command quantity");
        var stop=start();steps(stop,2);stop.stop();check(!stop.done(),"stopping must still reconcile a dispatched task");cloud.complete("合成完成：石头 ×8");cloud.quote=quote(0);steps(stop,4);check(stop.done()&&cloud.commands==1,"stop must finish current verification without next dispatch");
        var saveFailure=start();Files.delete(file);Files.createDirectory(file);Files.writeString(file.resolve("keep"),"keep");steps(saveFailure,4);check(saveFailure.done()&&cloud.commands==0,"failed intent persistence must prevent command dispatch");
        System.out.println("Passed actual material queue with offline transport: durable dispatch, success, disconnect, shortage, rejection, timeout, late inventory, stop and persistence failure; no network/game actions");
    }
}
