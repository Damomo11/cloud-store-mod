package dev.cloudflight;
import java.nio.file.*;import java.util.*;
import net.minecraft.client.Minecraft;
public final class WarehouseImportTest {
 private static final Minecraft MC=Minecraft.getInstance();
 private static void await(HubWarehouse w)throws Exception {long end=System.currentTimeMillis()+8000;do{MC.drain();w.tick();if(w.loggedIn()&&!w.busy())return;Thread.sleep(5);}while(System.currentTimeMillis()<end);throw new AssertionError(w.status());}
 private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
 public static void main(String[] args)throws Exception {
  Path dir=Files.createTempDirectory("warehouse-materials-");String endpoint=args[0];var settings=new HubCloudSettings(dir.resolve("warehouse.json"));settings.get("a".repeat(24)+"/fixtureplayer").endpoint=endpoint;settings.save();
  MC.player=new Minecraft.Player();MC.level=new Object();MC.connection=new Minecraft.Connection();
  HubWarehouse w=new HubWarehouse(new FlightClient(),dir);await(w);
  var zero=new HubWarehouse.Item("item:minecraft:oak_stairs","minecraft:oak_stairs","橡木楼梯","",0,0,null);
  w.addCraftTarget(zero.id(),12);
  check(w.cart().equals(Map.of("item:minecraft:oak_stairs",12L)),"An out-of-stock item must be addable to the cart before crafting");
  w.clearCart();
  w.importMaterials(Map.of("minecraft:stone",64L,"minecraft:redstone",7L));await(w);
  check(w.cart().equals(Map.of("item:minecraft:stone",64L,"item:minecraft:redstone",7L)),"Target item IDs and exact quantities enter the cart");
  var response=new HubCloudApi(endpoint).request("/api/requests",null);String data=response.toString();
  check(data.contains("withdraw/plan")&&!data.contains("POST /api/action/withdraw\""),"Import only previews and does not place an order");
  check(data.contains("\\\"item\\\":\\\"minecraft:stone\\\"")&&!data.contains("dataBase64")&&!data.contains("sourceKey"),"Only item identifiers and counts leave the client");
  check(w.itemByKey("item:minecraft:redstone").id().equals("minecraft:redstone"),"Materials absent from cached stock remain visible");
  w.withdraw("",false);await(w);
  data=new HubCloudApi(endpoint).request("/api/requests",null).toString();
  check(w.cart().isEmpty()&&data.contains("POST /api/action/withdraw\""),"Only explicit withdrawal submits the order");
  check(!data.contains("\\\"itemKey\\\":\\\"item:"),"Internal cart markers never become fingerprints");
  for(var invalid:List.of(Map.of("stone",1L),Map.of("minecraft:stone",0L),Map.of("minecraft:stone",1_000_000_001L)))try{w.importMaterials(invalid);throw new AssertionError("Invalid request accepted");}catch(IllegalArgumentException expected){}
  var tooMany=new HashMap<String,Long>();for(int i=0;i<129;i++)tooMany.put("minecraft:material_"+i,1L);
  try{w.importMaterials(tooMany);throw new AssertionError("Oversized list accepted");}catch(IllegalArgumentException expected){}
  System.out.println("Passed local material import, explicit confirmation, target-ID ordering and bounds checks");
 }
}
