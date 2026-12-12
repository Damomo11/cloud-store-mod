package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.FlightClient;
import dev.cloudflight.HubCloudApi;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/** Only confirmed loose deliveries and their observed bucket conversions earn return credit. */
final class BuildReturns {
    private final String scope,owner;
    private final Map<Item,Long> baseline,credit=new LinkedHashMap<>();
    private Map<Item,Long> previous;
    private Item used;
    private long useUntil;
    private int emptyConversions;
    private boolean blocked;
    private long retryAt;
    BuildReturns(String scope,String owner,Map<Item,Long> inventory){
        this.scope=scope;this.owner=owner;this.baseline=new LinkedHashMap<>(inventory);previous=inventory;
    }
    boolean enabled(){
        var cloud=FlightClient.instance().warehouse();
        return !blocked && BuildTime.now()>=retryAt && cloud.loggedIn() && owner.equals(cloud.owner()) && owner.equals(cloud.defaultOwner())
            && BuildProjects.data().autoReturn(scope);
    }
    static boolean eligible(Item item){
        return item==Items.BUCKET || item==Items.WATER_BUCKET || item==Items.POWDER_SNOW_BUCKET ||
            item instanceof BlockItem b && !(b.getBlock() instanceof ShulkerBoxBlock) && !item.getDefaultInstance().isDamageableItem();
    }
    void received(Map<Item,Long> delivered,Map<Item,Long> actual){
        observe(actual,BuildTime.now());
        delivered.forEach((item,n)->{
            if(eligible(item)&&n>0)credit.merge(item,n,Long::sum);
        });
        trim(actual);
    }
    void used(Item item,long now){
        if((item==Items.WATER_BUCKET||item==Items.POWDER_SNOW_BUCKET) && credit.containsKey(item)){
            used=item;useUntil=now+1500;
        }
    }
    void observe(Map<Item,Long> actual,long now){
        if(now>useUntil){used=null;emptyConversions=0;}
        if(used!=null && count(previous,used)>count(actual,used) && credit.containsKey(used)){
            emptyConversions++;used=null;
        }
        credit.replaceAll((item,n)->n-Math.max(0,count(previous,item)-count(actual,item)));
        if(emptyConversions>0 && count(actual,Items.BUCKET)>count(previous,Items.BUCKET)){
            credit.merge(Items.BUCKET,1L,Long::sum);emptyConversions--;
        }
        trim(actual);previous=actual;
    }
    private void trim(Map<Item,Long> actual){
        credit.replaceAll((item,n)->Math.min(n,count(actual,item)-count(baseline,item)));
        credit.values().removeIf(n->n<=0);
    }
    private static long count(Map<Item,Long> items,Item item){return items.getOrDefault(item,0L);}
    Map<Item,Long> surplus(Set<Item> future,Map<Item,Long> window,boolean finish){
        var result=new LinkedHashMap<Item,Long>();
        credit.forEach((item,n)->{
            if(!finish && (future.contains(item)||window.containsKey(item)))return;
            long available=Math.min(n,count(previous,item)-count(baseline,item));
            if(available>0)result.put(item,available);
        });
        return result;
    }
    Set<Item> mergeable(){return credit.keySet();}
    void failed(boolean uncertain){
        if(uncertain)blocked=true;else retryAt=BuildTime.now()+60000;
    }
    JsonObject save(){
        var data=new JsonObject();data.addProperty("owner",owner);data.addProperty("blocked",blocked);
        data.add("baseline",encode(baseline));data.add("credit",encode(credit));data.add("previous",encode(previous));return data;
    }
    static BuildReturns restore(String scope,String owner,JsonObject saved,Map<Item,Long> actual){
        if(saved==null||!owner.equals(HubCloudApi.text(saved,"owner","")))return new BuildReturns(scope,owner,actual);
        var result=new BuildReturns(scope,owner,decode(saved.getAsJsonObject("baseline")));
        result.blocked=HubCloudApi.flag(saved,"blocked");
        var prior=decode(saved.getAsJsonObject("previous"));
        decode(saved.getAsJsonObject("credit")).forEach((item,n)->{
            if(eligible(item)&&count(prior,item)==count(actual,item))result.credit.put(item,n);
        });
        result.previous=actual;result.trim(actual);return result;
    }
    static JsonObject encode(Map<Item,Long> items){
        var data=new JsonObject();GhastSupply.ids(items).forEach(data::addProperty);return data;
    }
    static Map<Item,Long> decode(JsonObject data){
        var result=new LinkedHashMap<Item,Long>();
        for(var e:data.entrySet()){
            var key=Identifier.tryParse(e.getKey());long n=e.getValue().getAsBigDecimal().longValueExact();
            if(key==null||!BuiltInRegistries.ITEM.containsKey(key)||n<0||n>36*99)throw new IllegalStateException("回存物品记录无效");
            result.put(BuiltInRegistries.ITEM.getValue(key),n);
        }
        return result;
    }
}
