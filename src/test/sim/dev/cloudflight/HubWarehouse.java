package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.BuildSimEngine;
import java.util.function.Consumer;

public final class HubWarehouse {
    public record Item(String key,String id,String name,String detail,long loose,long boxed,JsonObject source){}
    public String owner(){return "offline-owner";}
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
        BuildSimEngine.active.request(path,body,success);
    }
}
