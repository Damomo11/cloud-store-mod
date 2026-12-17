package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.BuildSimEngine;
import java.util.function.Consumer;

public final class HubWarehouse {
    public record Item(String key,String id,String name,String detail,long loose,long boxed,JsonObject source){}
    public static final String OWNER="offline-owner";
    public String owner(){return OWNER;}
    public boolean privateMode(){return BuildSimEngine.active.buildStore;}
    public String defaultOwner(){return owner();}
    public String selfName(){return "Builder";}
    public String effectiveBot(){return "SimBot";}
    public boolean loggedIn(){return true;}
    public boolean busy(){return false;}
    public String craftPending(){return "";}
    public void watch(boolean active){}
    public void buildingStopped(){}
    public Item itemByKey(String key){return null;}
    public void buildingRequest(String path,JsonObject body,Consumer<JsonObject> success,Consumer<String> failure){
        if(path.equals("/api/action/withdraw") && !dev.cloudflight.building.GhastBuilder.pendingOrder())throw new AssertionError("submit without original intent");
        BuildSimEngine.active.request(path,body,reply->{
            try{HubCloudApi.ownTask(reply);}catch(java.io.IOException invalid){failure.accept(invalid.getMessage());return;}
            success.accept(reply);
        },failure);
    }
}
