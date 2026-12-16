package dev.cloudflight;
import com.google.gson.*;import java.util.function.Consumer;import dev.cloudflight.building.*;
public final class HubWarehouse {
    public void craft(String item,long amount,String name,String requestId){
        java.util.UUID.fromString(requestId); craft(item,amount);
    }
    public boolean logged=true,active,failQuote,changeDuringQuote,busyFlag;public int commands;public long craftedAmount;public long receipt;public String pending="",reply="",craftedItem="",receiptAt="";public JsonObject quote,craftTask;
    public final java.util.List<String> submitted=new java.util.ArrayList<>();
    public int meFailures,planFailures,stockFailures;public final java.util.List<String> readRoutes=new java.util.ArrayList<>();public String readError="云仓连接失败：request timed out";
    public String owner(){return "owner-a";}public String defaultOwner(){return owner();}public String selfName(){return "Fixture";}
    public boolean loggedIn(){return logged;}public boolean busy(){return busyFlag;}public String craftPending(){return pending;}
    public long craftReceiptSequence(){return receipt;}public String lastCraftReceipt(){return reply;}public void buildingStopped(){}
    public void reconcileCraftWait(String item,String warehouse){if(item.equals(craftedItem)&&warehouse.equals(owner()))pending="";}
    public HubCraftReply.Notice lastCraftNotice(){return new HubCraftReply.Notice(receipt,receiptAt,craftedItem,owner(),HubCraftReply.kind(reply),reply);}
    public void buildingRequest(String route,JsonObject body,Consumer<JsonObject> success,Consumer<String> failure){
        readRoutes.add(route);
        if(route.equals("/api/action/withdraw/plan"))lastPlanBody=body;
        if(route.equals("/api/inventory/query")&&stockFailures>0){stockFailures--;failure.accept(readError);return;}
        if(route.equals("/api/me")&&meFailures>0){meFailures--;failure.accept(readError);return;}
        if(route.equals("/api/action/withdraw/plan")&&planFailures>0){planFailures--;failure.accept(readError);return;}
        if(route.equals("/api/me")){var result=new JsonObject();var task=new JsonObject();task.addProperty("type","craft");task.addProperty("phase","crafting");result.add("active",active?(craftTask==null?task:craftTask):JsonNull.INSTANCE);success.accept(result);}
        else if(failQuote)failure.accept("fixture timeout");else {if(changeDuringQuote)GhastInventory.have=java.util.Map.of("minecraft:stone",1L);var result=quote.deepCopy();if(route.equals("/api/inventory/query")){result.remove("craft");result.addProperty("stockOnly",true);}success.accept(result);}
    }
    public void craft(String item,long amount){if(!BuildProjects.data().action(BuildProjects.project.id()).get("pending").getAsBoolean())throw new AssertionError("dispatch before durable intent");commands++;submitted.add(item+"="+amount);craftedAmount=amount;pending=craftedItem=item;}
    public JsonObject lastPlanBody;
    public void craft(String item,long amount,String name){craft(item,amount);}
    public void complete(String text){pending=HubCraftReply.kind(text)==HubCraftReply.Kind.RECOVERY?craftedItem:"";reply=text;receiptAt=java.time.Instant.now().toString();receipt++;}
}
