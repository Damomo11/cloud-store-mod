package dev.cloudflight;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import dev.cloudflight.ui.warehouse.WarehouseComponentData;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;
public final class WarehouseVanillaTooltipTest {
 public static void main(String[] args) throws Exception {
  SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
  net.minecraft.core.HolderLookup.Provider lookup;
  if(BuildTarget.MINECRAFT.equals("26.1.2")) lookup=(net.minecraft.core.HolderLookup.Provider)VanillaRegistries.class.getMethod("createLookup").invoke(null);
  else {
   var world=VanillaRegistries.class.getMethod("createWorldLookup").invoke(null);
   lookup=(net.minecraft.core.HolderLookup.Provider)VanillaRegistries.class.getMethod("createReloadableLookup",net.minecraft.core.HolderLookup.Provider.class).invoke(null,world);
  }
  BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(pending -> pending.apply());
  var ops=lookup.createSerializationContext(JsonOps.INSTANCE);
  String[][] cases={
   {"custom_name","{\"text\":\"Named\",\"color\":\"red\",\"italic\":true}"},
   {"lore","[\"{\\\"text\\\":\\\"Lore\\\",\\\"color\\\":\\\"blue\\\"}\"]"},
   {"attribute_modifiers","[{\"type\":\"minecraft:attack_damage\",\"id\":\"minecraft:test\",\"amount\":2,\"operation\":\"add_value\",\"slot\":\"mainhand\"}]"},
   {"potion_contents","{\"potion\":\"minecraft:swiftness\"}"},
   {"fireworks","{\"flightDuration\":2,\"explosions\":[{\"shape\":\"star\",\"colors\":[255],\"fadeColors\":[123],\"hasTrail\":true,\"hasTwinkle\":false}]}"},
   {"banner_patterns","[{\"pattern\":\"minecraft:cross\",\"color\":\"red\"}]"},
   {"bundle_contents","[{\"itemId\":\"minecraft:apple\",\"itemCount\":16,\"components\":[]}]"},
   {"charged_projectiles","[{\"itemId\":\"minecraft:arrow\",\"itemCount\":1,\"components\":[]}]"}
  };
  for(var row:cases){
   var type=BuiltInRegistries.DATA_COMPONENT_TYPE.getValue(Identifier.parse("minecraft:"+row[0]));
   var json=WarehouseComponentData.vanilla(row[0],JsonParser.parseString(row[1]),(r,id)->null);
   var result=type.codec().parse(ops,json);
   if(result.result().isEmpty()) throw new AssertionError(row[0]+": "+result.error());
   if(row[0].equals("bundle_contents")) {
    var bundle=new ItemStack(Items.BUNDLE);
    bundle.set(DataComponents.BUNDLE_CONTENTS,DataComponents.BUNDLE_CONTENTS.codec().parse(ops,json).getOrThrow());
    if(bundle.getTooltipImage().isEmpty()) throw new AssertionError("Native bundle preview is missing");
   }
   System.out.println("Vanilla codec accepted "+row[0]);
  }
  var stack=new ItemStack(Items.DIAMOND_PICKAXE); stack.set(DataComponents.DAMAGE,17);
  var lines=stack.getTooltipLines(Item.TooltipContext.EMPTY,null,TooltipFlag.NORMAL);
  if(lines.isEmpty()||stack.getDamageValue()!=17||!stack.isBarVisible())throw new AssertionError("Durability rendering contract");
  System.out.println("Native tooltip and durability fields verified without starting a game client");
 }
}
