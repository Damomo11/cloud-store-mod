package dev.cloudflight;
import com.google.gson.*;import java.util.*;import java.util.function.Consumer;
public final class HubWarehouse {
    public record Item(String key,String id,String name,String detail,long loose,long boxed,JsonObject source){}
    public boolean busyFlag,active;public int requests,posts,mutations,meFailures;public JsonObject offlineInventory,offlineQuote,lastBody;public boolean quoteShortage,directMode;public String trackedStatus="";public long delivered;public final List<String> submittedIds=new ArrayList<>();
    public String owner(){return "owner-a";}public String defaultOwner(){return owner();}public String selfName(){return "Fixture";}public String effectiveBot(){return "XMCBot01";}
    public boolean loggedIn(){return true;}public boolean busy(){return busyFlag;}public void watch(boolean value){}
    public String status(){return "fixture";}public String activeTaskMessage(){return "";}public String constructionTaskProgress(){return "";}public String craftPending(){return "";}public long craftReceiptSequence(){return 0;}
    public HubCraftReply.Notice lastCraftNotice(){return new HubCraftReply.Notice(0,"","","",HubCraftReply.Kind.OTHER,"");}
    public void craft(String item,long amount){throw new AssertionError("No crafting in a receipt test");}public void endCraftWait(){}
    public Item itemByKey(String key){return null;}
    public void buildingRequest(String route,JsonObject body,Consumer<JsonObject> success,Consumer<String> failure){
        if(body!=null){posts++;lastBody=body.deepCopy();}requests++;
        if(route.equals("/api/me")&&meFailures>0){meFailures--;failure.accept("temporary fixture connection failure");return;}
        if(route.startsWith("/api/inventory?")&&offlineInventory!=null){success.accept(offlineInventory.deepCopy());return;}
        if(route.equals("/api/action/withdraw/plan")&&offlineQuote!=null){success.accept(offlineQuote.deepCopy());return;}
        if(route.equals("/api/action/withdraw/plan")&&offlineInventory!=null){var r=new JsonObject();var shortage=new JsonArray();if(quoteShortage)shortage.add(new JsonObject());r.add("shortages",shortage);success.accept(r);return;}
        if(route.equals("/api/action/withdraw/status")){
            var r=new JsonObject();var original=new JsonObject();original.add("requestId",body.get("requestId"));original.addProperty("status",trackedStatus);
            var receipt=new JsonObject();var rows=new JsonArray();if(delivered>0){var row=new JsonObject();row.addProperty("itemId","minecraft:stone");row.addProperty("amount",delivered);rows.add(row);}
            receipt.add("delivered",rows);original.add("receipt",receipt);r.add("withdrawal",original);r.add("active",active?new JsonObject():JsonNull.INSTANCE);
            success.accept(r);return;
        }
        if(route.equals("/api/action/withdraw")&&offlineInventory!=null){
            if(body.has("requestId"))submittedIds.add(body.get("requestId").getAsString());
            for(var e:body.getAsJsonArray("items")){
                var row=e.getAsJsonObject();String key=row.get("itemKey").getAsString();
                if(directMode){if(!row.get("looseOnly").getAsBoolean() || !key.startsWith("minecraft:stone|"))throw new AssertionError("Direct receipt lost loose delivery mode");}
                else if(!key.equals("minecraft:shulker_box|"+"a".repeat(40)))throw new AssertionError("Nonempty/unknown box was ordered");
            }
            mutations++;success.accept(new JsonObject());return;
        }
        if(!route.equals("/api/me"))throw new AssertionError("Unexpected request "+route);var result=new JsonObject();result.add("active",active?new JsonObject():JsonNull.INSTANCE);success.accept(result);
    }
}
