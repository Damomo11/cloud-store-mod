package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.ui.warehouse.WarehouseComponentData;
import dev.cloudflight.ui.warehouse.WarehouseContainerContents;

public final class WarehouseContainerTest {
    private static int checks;
    private static void check(boolean value,String description) { checks++; if (!value) throw new AssertionError(description); }
    private static JsonObject source(JsonArray slots) {
        JsonObject data = new JsonObject(); data.add("contents",slots);
        JsonObject component = new JsonObject(); component.addProperty("type","container"); component.add("data",data);
        JsonArray components = new JsonArray(); components.add(component);
        JsonObject meta = new JsonObject(); meta.add("components",components);
        JsonObject source = new JsonObject(); source.addProperty("metaJson",meta.toString()); source.addProperty("available",584);
        return source;
    }
    private static JsonObject stack(String id,int count) {
        JsonObject row = new JsonObject(); row.addProperty("itemId",id); row.addProperty("itemCount",count); return row;
    }
    public static void main(String[] args) {
        JsonArray full = new JsonArray(); for (int i=0;i<27;i++) full.add(stack("minecraft:stone",64));
        var preview = WarehouseContainerContents.parse("minecraft:purple_shulker_box",source(full));
        check(preview.known() && preview.exactSlots(),"Wire container data is an exact slot preview");
        check(preview.slots().size()==27 && preview.total()==1728,"Show one box, never multiply by warehouse box stock");
        JsonArray sparse = new JsonArray(); sparse.add(JsonNull.INSTANCE); sparse.add(stack("minecraft:air",0)); sparse.add(stack("minecraft:diamond",16));
        preview = WarehouseContainerContents.parse("minecraft:shulker_box",source(sparse));
        check(preview.slots().size()==1 && preview.slots().get(0).index()==2,"Empty slots retain their positions");
        JsonObject encoded = JsonParser.parseString("""
            {"components":{"minecraft:container":[{"slot":8,"item":{"id":"minecraft:diamond_sword","count":1,"components":{"minecraft:damage":17}}}]}}
            """).getAsJsonObject();
        preview = WarehouseContainerContents.parse("minecraft:shulker_box",encoded);
        check(preview.slots().get(0).index()==8,"Explicit slot positions are preserved");
        check(preview.slots().get(0).source().getAsJsonObject("components").get("minecraft:damage").getAsInt()==17,"Nested item components survive parsing");
        JsonObject legacy = new JsonObject();
        legacy.addProperty("nbtJson","""
            {"type":"compound","value":{"BlockEntityTag":{"type":"compound","value":{"Items":{"type":"list","value":{"type":"compound","value":[{"Slot":{"type":"byte","value":19},"id":{"type":"string","value":"minecraft:apple"},"Count":{"type":"byte","value":7}}]}}}}}}
            """);
        preview = WarehouseContainerContents.parse("minecraft:shulker_box",legacy);
        check(preview.slots().get(0).index()==19 && preview.total()==7,"Legacy NBT item lists decode without losing slot numbers");
        JsonObject summary = JsonParser.parseString("{\"shulkerContents\":[{\"itemId\":\"minecraft:stone\",\"amount\":1728}]}").getAsJsonObject();
        preview = WarehouseContainerContents.parse("minecraft:shulker_box",summary);
        check(preview.known() && !preview.exactSlots() && preview.slots().size()==1,"Aggregate totals never invent an exact arrangement");
        check(preview.summary().contains("汇总") && preview.total()==1728,"Aggregate preview is explicitly labelled");
        check(!WarehouseContainerContents.parse("minecraft:shulker_box",new JsonObject()).known(),"Missing contents are not declared empty");
        check(WarehouseContainerContents.parse("minecraft:shulker_box",source(new JsonArray())).known(),"An explicitly empty container is known empty");
        check(!WarehouseContainerContents.parse("minecraft:stone",new JsonObject()).container(),"Ordinary items do not get container grids");
        JsonArray invalid = JsonParser.parseString("[{\"slot\":28,\"itemId\":\"minecraft:stone\",\"itemCount\":64},{\"slot\":0,\"itemId\":\"minecraft:stone\",\"itemCount\":-1}]").getAsJsonArray();
        preview = WarehouseContainerContents.parse("minecraft:shulker_box",source(invalid));
        check(preview.incomplete() && !preview.summary().contains("空盒"),"Invalid data is marked incomplete instead of empty");
        JsonArray duplicate = JsonParser.parseString("[{\"slot\":0,\"itemId\":\"minecraft:stone\",\"itemCount\":64},{\"slot\":0,\"itemId\":\"minecraft:diamond\",\"itemCount\":3}]").getAsJsonArray();
        preview = WarehouseContainerContents.parse("minecraft:shulker_box",source(duplicate));
        check(preview.incomplete() && preview.slots().size()==1,"Duplicate positions cannot double count a slot");
        JsonElement lore = WarehouseComponentData.vanilla("lore",JsonParser.parseString("[\"{\\\"text\\\":\\\"note\\\",\\\"color\\\":\\\"red\\\"}\"]"),(r,id)->null);
        check(lore.getAsJsonArray().get(0).getAsJsonObject().get("color").getAsString().equals("red"),"Serialized lore preserves vanilla text styles");
        JsonElement potion = WarehouseComponentData.vanilla("potion_contents",JsonParser.parseString("{\"potionId\":3,\"customColor\":123,\"customName\":null,\"customEffects\":[{\"effectId\":1,\"duration\":400,\"showParticles\":false}]}"),(registry,id)->registry.equals("potion")?"minecraft:swiftness":"minecraft:speed");
        check(potion.getAsJsonObject().get("potion").getAsString().equals("minecraft:swiftness"),"Numeric potion IDs use supplied registry identities");
        JsonObject effect = potion.getAsJsonObject().getAsJsonArray("custom_effects").get(0).getAsJsonObject();
        check(effect.get("id").getAsString().equals("minecraft:speed") && !effect.get("show_particles").getAsBoolean(),"Effects and display flags convert to vanilla format");
        check(!potion.getAsJsonObject().has("custom_name"),"Absent optional potion fields stay absent");
        JsonObject fireworks = WarehouseComponentData.vanilla("fireworks",JsonParser.parseString("{\"flightDuration\":2,\"explosions\":[{\"shape\":\"star\",\"fadeColors\":[255],\"hasTrail\":true}]}"),(r,id)->null).getAsJsonObject();
        check(fireworks.get("flight_duration").getAsInt()==2 && fireworks.getAsJsonArray("explosions").get(0).getAsJsonObject().get("has_trail").getAsBoolean(),"Firework flight and explosion details retain their meaning");
        JsonObject custom = WarehouseComponentData.vanilla("custom_data",JsonParser.parseString("{\"MyCustomCase\":{\"customColor\":42}}"),(r,id)->null).getAsJsonObject();
        check(custom.getAsJsonObject("MyCustomCase").has("customColor"),"Custom plugin data keys are never renamed");
        JsonArray projectile = WarehouseComponentData.vanilla("charged_projectiles",JsonParser.parseString("[{\"itemId\":\"minecraft:arrow\",\"itemCount\":1,\"components\":[]}]"),(r,id)->null).getAsJsonArray();
        check(projectile.get(0).getAsJsonObject().get("id").getAsString().equals("minecraft:arrow"),"Loaded projectiles become vanilla stack data");
        System.out.println("Passed " + checks + " container layout and component conversion checks");
    }
}
