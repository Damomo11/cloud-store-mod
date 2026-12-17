package dev.cloudflight;
import com.google.gson.*;import java.util.*;import java.util.function.Consumer;
public final class HubWarehouse {
    public boolean privateMode(){return false;}
    public void craft(String item,long amount,String name,String requestId){
        java.util.UUID.fromString(requestId); craft(item,amount);
    }
    public record Item(String key,String id,String name,String detail,long loose,long boxed,JsonObject source){}
    public boolean busyFlag,active;public int requests,posts,mutations,meFailures;public JsonObject offlineInventory,offlineQuote,lastBody;public boolean quoteShortage,directMode;public String trackedStatus="";public long delivered;public final List<String> submittedIds=new ArrayList<>();
    public boolean deferMe,invalidMe;private Consumer<JsonObject> delayedMe;private JsonObject delayedReply;public String pendingCraft="",directItem="minecraft:stone";public int crafts;public HubCraftReply.Notice craftNotice=new HubCraftReply.Notice(0,"","","",HubCraftReply.Kind.OTHER,"");
    public String owner(){return "owner-a";}public String defaultOwner(){return owner();}public String selfName(){return "Fixture";}public String effectiveBot(){return "XMCBot01";}
    public boolean loggedIn(){return true;}public boolean busy(){return busyFlag;}public void watch(boolean value){}
    public String status(){return "fixture";}public String activeTaskMessage(){return "";}public String constructionTaskProgress(){return "";}public String craftPending(){return pendingCraft;}public long craftReceiptSequence(){return 0;}
    public HubCraftReply.Notice lastCraftNotice(){return craftNotice;}
    public void completeMe(){var callback=delayedMe;delayedMe=null;callback.accept(delayedReply);}
    public void craft(String item,long amount){
        var intent=dev.cloudflight.building.BuildProjects.data().action(dev.cloudflight.building.BuildProjects.running().id());
        if(!intent.get("pending").getAsBoolean()||!intent.get("itemId").getAsString().equals(item)||intent.get("amount").getAsLong()!=amount||!pendingCraft.isEmpty())throw new AssertionError("Craft must match one existing intent");
        crafts++;pendingCraft=item;
    }
    public void endCraftWait(){pendingCraft="";}
    public Item cached;
    public JsonObject offlineRequote;
    public JsonElement statusReceipt;
    public JsonObject returnHistory;
    public String updatedAt="";
    public boolean omitOwnActive;
    public int historyReads;
    public boolean returnsSupported;
    public String returnRoute="";
    public String activePhase="";
    public int queuedCount;
    public Item itemByKey(String key){return cached!=null && cached.key().equals(key)?cached:null;}
    public void buildingRequest(String route,JsonObject body,Consumer<JsonObject> success,Consumer<String> failure){
        if(body!=null){posts++;lastBody=body.deepCopy();}requests++;
        if(route.equals(HubCloudApi.withdrawalReturns(owner(),selfName()))){
            if(body!=null||returnHistory==null)throw new AssertionError("Unexpected write or history lookup");
            historyReads++;success.accept(returnHistory.deepCopy());return;
        }
        if(route.equals("/api/me")&&meFailures>0){meFailures--;failure.accept("temporary fixture connection failure");return;}
        if(route.startsWith("/api/inventory?")&&offlineInventory!=null){success.accept(offlineInventory.deepCopy());return;}
        if(route.equals("/api/action/withdraw/plan") && offlineRequote!=null && body.getAsJsonArray("items").get(0).getAsJsonObject().has("itemKey")){success.accept(offlineRequote.deepCopy());return;}
        if(route.equals("/api/action/withdraw/plan")&&offlineQuote!=null){success.accept(offlineQuote.deepCopy());return;}
        if(route.equals("/api/action/withdraw/plan")&&offlineInventory!=null){
            var quote=new JsonObject();var shortage=new JsonArray();var requested=new JsonArray();var allocations=new JsonArray();
            for(var line:body.getAsJsonArray("items"))for(var candidate:offlineInventory.getAsJsonArray("items")){
                var request=line.getAsJsonObject();var allocation=candidate.getAsJsonObject().deepCopy();
                if(!allocation.get("itemKey").equals(request.get("itemKey")))continue;
                allocation.add("amount",request.get("amount"));requested.add(allocation.deepCopy());
                if(quoteShortage)shortage.add(allocation);else allocations.add(allocation);
            }
            quote.add("requests",requested);quote.add("allocations",allocations);quote.add("shortages",shortage);quote.add("shortage",shortage.deepCopy());success.accept(quote);return;
        }
        if(route.equals("/api/action/deposit")||route.equals("/api/action/withdraw-deposit")){
            if(!returnsSupported||!body.has("requestId"))throw new AssertionError("untracked deposit");
            returnRoute=route;mutations++;submittedIds.add(body.get("requestId").getAsString());success.accept(new JsonObject());return;
        }
        if(route.equals("/api/action/withdraw/status")){
            var r=new JsonObject();var original=new JsonObject();original.add("requestId",body.get("requestId"));original.addProperty("status",trackedStatus);
            var receipt=new JsonObject();var rows=new JsonArray();if(delivered>0){var row=new JsonObject();row.addProperty("itemId","minecraft:stone");row.addProperty("amount",delivered);rows.add(row);}
            receipt.add("delivered",rows);original.add("receipt",statusReceipt==null?receipt:statusReceipt);r.add("withdrawal",original);r.add("active",active?new JsonObject():JsonNull.INSTANCE);
            original.addProperty("updatedAt",updatedAt);if(!omitOwnActive)r.add("ownActive",r.get("active"));
            success.accept(r);return;
        }
        if(route.equals("/api/action/withdraw")&&offlineInventory!=null){
            if(body.has("requestId"))submittedIds.add(body.get("requestId").getAsString());
            for(var e:body.getAsJsonArray("items")){
                var row=e.getAsJsonObject();String key=row.get("itemKey").getAsString();
                if(directMode){if(!row.get("looseOnly").getAsBoolean() || !key.startsWith(directItem+"|"))throw new AssertionError("Unexpected direct receipt");}
                else if(!key.equals("minecraft:shulker_box|"+"a".repeat(40)))throw new AssertionError("Nonempty/unknown box was ordered");
            }
            mutations++;success.accept(new JsonObject());return;
        }
        if(!route.equals("/api/me"))throw new AssertionError("Unexpected request "+route);var result=new JsonObject();
        var task=new JsonObject();if(!activePhase.isEmpty())task.addProperty("phase",activePhase);if(queuedCount>0)task.addProperty("queuedCount",queuedCount);
        result.add("active",active?task:JsonNull.INSTANCE);
        if(returnsSupported)result.addProperty("buildReturnVersion",1);
        if(invalidMe)result.remove("active");
        if(deferMe){delayedMe=success;delayedReply=result;}else success.accept(result);
    }
}
