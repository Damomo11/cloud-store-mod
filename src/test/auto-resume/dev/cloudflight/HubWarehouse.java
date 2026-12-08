package dev.cloudflight;
import com.google.gson.*;import java.util.function.Consumer;
public final class HubWarehouse {
    public boolean login=true,ready,defer;public int loginAttempts,requests;public String owner="owner-a";
    public Consumer<JsonObject> callback;
    public boolean loggedIn(){return login;}public boolean busy(){return false;}public String owner(){return owner;}public String defaultOwner(){return owner;}
    public String craftPending(){return "";}public void retryBuildingLogin(){loginAttempts++;}
    public void buildingRequest(String route,JsonObject body,Consumer<JsonObject> success,Consumer<String> failure){
        if(!route.equals("/api/bots/ready")||body!=null)throw new AssertionError("readiness emitted an unexpected operation");requests++;
        if(defer){callback=success;return;}var result=new JsonObject();result.addProperty("ready",ready);success.accept(result);
    }
}
