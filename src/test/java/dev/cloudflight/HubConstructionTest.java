package dev.cloudflight;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.cloudflight.building.BuildProjectData;
import java.nio.file.Files;
import java.util.UUID;

/** A pending QQ change remains visible until that QQ confirms, without any network or game. */
public final class HubConstructionTest {
    public static void main(String[] args)throws Exception{
        var file=Files.createTempDirectory("qq-final-audit").resolve("build-projects.json");
        var data=new BuildProjectData(file);
        var p=data.create("城堡","a".repeat(24)+"/"+UUID.randomUUID(),"minecraft:overworld","test",new JsonObject(),"b".repeat(64),"");
        data.update(p.id(),"complete","施工结束并保留遗留清单",13888,8,110,false,"","");
        var geometry=new JsonObject();geometry.addProperty("totalTargets",24705);geometry.addProperty("scanComplete",true);geometry.addProperty("unknown",0);
        geometry.addProperty("scope",p.scope());geometry.addProperty("sourceSha256",p.sourceSha256());data.check(p.id(),geometry);data.save();
        var legacy=JsonParser.parseString(Files.readString(file)).getAsJsonObject();legacy.remove("finalCountsAudited");Files.writeString(file,legacy.toString());
        var restored=new BuildProjectData(file);var row=new JsonObject();HubConstruction.savedProgress(row,restored.get(p.id()));
        if(row.get("total").getAsLong()!=24705||row.get("retained").getAsLong()!=8||restored.get(p.id()).confirmed()!=24697)throw new AssertionError("QQ reported per-run progress after restart");
        row.addProperty("projectId",p.id());var live=new JsonObject();live.addProperty("projectId",UUID.randomUUID().toString());
        live.addProperty("activeZone","-1,2");live.addProperty("zoneIndex",2);live.addProperty("zoneTotal",4);live.addProperty("unverifiedZones",7);
        HubConstruction.liveProgress(row,live);
        if(row.has("activeZone"))throw new AssertionError("zone diagnostics crossed projects");
        live.addProperty("projectId",p.id());HubConstruction.liveProgress(row,live);
        if(!row.get("activeZone").getAsString().equals("-1,2")||row.get("zoneIndex").getAsInt()!=2||row.get("unverifiedZones").getAsInt()!=7||row.get("total").getAsLong()!=24705)
            throw new AssertionError("live zone diagnostics replaced saved counts or were dropped");
        restored.update(p.id(),"complete","重新验收",24000,2,110,false,"","");restored.save();
        if(new BuildProjectData(file).get(p.id()).confirmed()!=24000)throw new AssertionError("past geometry overrode a new final audit");
        legacy.getAsJsonObject("checks").getAsJsonObject(p.id()).addProperty("sourceSha256","c".repeat(64));Files.writeString(file,legacy.toString());
        if(new BuildProjectData(file).get(p.id()).confirmed()!=13888)throw new AssertionError("unrelated projection used as completion evidence");
        var client=new HubConstruction(null);
        var code=HubConstruction.class.getDeclaredField("code");code.setAccessible(true);code.set(client,"12ABCDEF");
        var expires=HubConstruction.class.getDeclaredField("codeExpiresAt");expires.setAccessible(true);
        expires.setLong(client,System.currentTimeMillis()-1000);
        if(!client.code().isEmpty())throw new AssertionError("Expired binding code is still available to copy");
        expires.setLong(client,System.currentTimeMillis()+600000);
        var candidate=HubConstruction.class.getDeclaredField("candidate");candidate.setAccessible(true);candidate.set(client,"123456789");
        var accept=HubConstruction.class.getDeclaredMethod("acceptPreferences",JsonObject.class);accept.setAccessible(true);
        for(String qq:new String[]{"","987654321"}){
            var prefs=new JsonObject();prefs.addProperty("qq",qq);accept.invoke(client,prefs);
            if(!client.code().equals("12ABCDEF")||!client.candidate().equals("123456789"))throw new AssertionError("Refreshing the old binding erased the new QQ's confirmation code");
        }
        var confirmed=new JsonObject();confirmed.addProperty("qq","123456789");accept.invoke(client,confirmed);
        if(!client.code().isEmpty()||!client.candidate().isEmpty())throw new AssertionError("Confirmed binding kept an obsolete confirmation code");
        System.out.println("Passed pending QQ binding changes, old-account refresh and matching confirmation without a game or network");
    }
}
