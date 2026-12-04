package dev.cloudflight;
import com.google.gson.*;import java.util.*;import java.util.function.Consumer;
public final class HubWarehouse {
    public record Item(String key,String id,String name,String detail,long loose,long boxed,JsonObject source){}
    public boolean busyFlag,active;public int requests,posts;
    public String owner(){return "owner-a";}public String defaultOwner(){return owner();}public String selfName(){return "Fixture";}public String effectiveBot(){return "XMCBot01";}
    public boolean loggedIn(){return true;}public boolean busy(){return busyFlag;}public void watch(boolean value){}
    public String status(){return "fixture";}public String activeTaskMessage(){return "";}public String craftPending(){return "";}public long craftReceiptSequence(){return 0;}
    public HubCraftReply.Notice lastCraftNotice(){return new HubCraftReply.Notice(0,"","","",HubCraftReply.Kind.OTHER,"");}
    public void craft(String item,long amount){throw new AssertionError("No crafting in a receipt test");}public void endCraftWait(){}
    public void buildingRequest(String route,JsonObject body,Consumer<JsonObject> success,Consumer<String> failure){
        if(body!=null)posts++;if(!route.equals("/api/me"))throw new AssertionError("Unexpected request "+route);requests++;var result=new JsonObject();result.add("active",active?new JsonObject():JsonNull.INSTANCE);success.accept(result);
    }
}
