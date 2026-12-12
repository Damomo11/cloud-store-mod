package dev.cloudflight.building;

import dev.cloudflight.*;
import java.util.*;

/** Persist completion/failed replies on the original intent. Completion still requires stock verification. */
public final class BuildMaterialReply {
    private BuildMaterialReply() {}
    public static boolean matches(com.google.gson.JsonObject action,HubCraftReply.Notice receipt){
        String name=action.has("preview")&&action.get("preview").isJsonObject()?HubCloudApi.text(action.getAsJsonObject("preview"),"name",""):"";
        return HubCraftReply.matchesOrder(receipt.message(),HubCloudApi.text(action,"itemId",""),name,HubCloudApi.number(action,"amount",0));
    }
    public static com.google.gson.JsonObject intent(BuildProjectData.Project project,String owner,String item,long amount,String origin){
        var action=new com.google.gson.JsonObject();action.addProperty("pending",true);action.addProperty("requestId",UUID.randomUUID().toString());action.addProperty("at",java.time.Instant.now().toString());action.addProperty("owner",owner);action.addProperty("sourceSha256",project.sourceSha256());action.addProperty("itemId",item);action.addProperty("amount",amount);action.addProperty("origin",origin);return action;
    }
    public static boolean record(BuildProjectData.Project project,HubCraftReply.Notice receipt)throws Exception {
        var action=BuildProjects.data().action(project.id());
        if(!matches(action,receipt))return false;
        if(!action.has("pending")||!action.get("pending").getAsBoolean()||!HubCloudApi.text(action,"itemId","").equals(receipt.item())||!HubCloudApi.text(action,"owner","").equals(receipt.owner())||receipt.kind()==HubCraftReply.Kind.OTHER)return false;
        if(action.has("at")&&java.time.Instant.parse(receipt.at()).isBefore(java.time.Instant.parse(action.get("at").getAsString())))return false;
        if(HubCloudApi.text(action,"receiptAt","").equals(receipt.at())&&HubCloudApi.text(action,"message","").equals(receipt.message()))return false;
        boolean pending=receipt.kind()!=HubCraftReply.Kind.FAILED;
        action.addProperty("pending",pending);action.addProperty("outcome",receipt.kind()==HubCraftReply.Kind.RECOVERY?"recovery_required":receipt.kind()==HubCraftReply.Kind.FAILED?"failed":"completion_unverified");action.addProperty("message",receipt.message());action.addProperty("receiptAt",receipt.at());
        if(!pending)action.addProperty("resolvedAt",receipt.at());BuildProjects.data().action(project.id(),action);
        BuildProjects.log(project,receipt.kind()==HubCraftReply.Kind.RECOVERY?"material_craft_recovery_required":receipt.kind().error()?"material_queue_failed":"material_craft_completion_received",receipt.message(),Map.of("receipt",receipt,"action",action));return true;
    }
}
