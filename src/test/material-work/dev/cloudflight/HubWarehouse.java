package dev.cloudflight;
import com.google.gson.*;import java.util.function.Consumer;import dev.cloudflight.building.*;
public final class HubWarehouse {
    public boolean logged=true,active,failQuote,changeDuringQuote;public int commands;public long receipt;public String pending="",reply="";public JsonObject quote;
    public String owner(){return "owner-a";}public String defaultOwner(){return owner();}public String selfName(){return "Fixture";}
    public boolean loggedIn(){return logged;}public boolean busy(){return false;}public String craftPending(){return pending;}
    public long craftReceiptSequence(){return receipt;}public String lastCraftReceipt(){return reply;}public void buildingStopped(){}
    public void buildingRequest(String route,JsonObject body,Consumer<JsonObject> success,Consumer<String> failure){
        if(route.equals("/api/me")){var result=new JsonObject();result.add("active",active?new JsonObject():JsonNull.INSTANCE);success.accept(result);}
        else if(failQuote)failure.accept("fixture timeout");else {if(changeDuringQuote)GhastInventory.have=java.util.Map.of("minecraft:stone",1L);success.accept(quote.deepCopy());}
    }
    public void craft(String item,long amount){if(!BuildProjects.data().action(BuildProjects.project.id()).get("pending").getAsBoolean())throw new AssertionError("dispatch before durable intent");commands++;pending=item;}
    public void complete(String text){pending="";reply=text;receipt++;}
}
