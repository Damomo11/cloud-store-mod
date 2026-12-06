package dev.cloudflight.ui.warehouse;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.Unit;
import dev.cloudflight.HubWarehouse;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/** Read-only presentation of server item components. The original itemKey is retained. */
public final class WarehouseItemInfo {
    public record Info(ItemStack icon, List<Component> lines, String searchText, Map<String,String> enchantments, WarehouseContainerContents.Preview contents) {}
    private record Cached(JsonObject source,String name,Info info) {}
    private record Search(JsonObject source,String text,Map<String,String> enchantments) {}
    private static final Map<String, Cached> CACHE = new LinkedHashMap<>(128, .75f, true);
    private static final Map<String, Search> SEARCH = new LinkedHashMap<>(128, .75f, true);
    private static Object connection;
    private static final Map<String,String> LABELS = Map.ofEntries(
        Map.entry("custom_name","自定义名称"), Map.entry("item_name","物品名称"), Map.entry("lore","描述"),
        Map.entry("damage","已损耐久"), Map.entry("max_damage","最大耐久"), Map.entry("unbreakable","不可破坏"),
        Map.entry("repair_cost","修复代价"), Map.entry("attribute_modifiers","属性修饰"), Map.entry("potion_contents","药水内容"),
        Map.entry("custom_data","自定义数据"), Map.entry("custom_model_data","模型数据"), Map.entry("dyed_color","染色"),
        Map.entry("trim","盔甲纹饰"), Map.entry("container","容器内容"), Map.entry("bundle_contents","收纳袋内容"),
        Map.entry("written_book_content","成书内容"), Map.entry("writable_book_content","书本内容"),
        Map.entry("profile","头颅资料"), Map.entry("map_id","地图编号"), Map.entry("fireworks","烟花"),
        Map.entry("firework_explosion","烟火效果"), Map.entry("banner_patterns","旗帜图案"),
        Map.entry("equippable","装备槽"), Map.entry("ominous_bottle_amplifier","不祥等级"),
        Map.entry("enchantment_glint_override","附魔光效"), Map.entry("food","食物属性"), Map.entry("consumable","使用效果")
    );
    private WarehouseItemInfo() {}

    private static void checkConnection(){
        Object current = Minecraft.getInstance().getConnection();
        if (current != connection) { connection = current; CACHE.clear(); SEARCH.clear(); }
    }
    public static Info get(HubWarehouse.Item item) {
        checkConnection();String key=item.key();
        Cached cached = CACHE.get(key);
        if (cached != null && cached.source()==item.source() && cached.name().equals(item.name())) return cached.info();
        Info value = build(item);
        if (CACHE.size() >= 8192) CACHE.remove(CACHE.keySet().iterator().next());
        CACHE.put(key, new Cached(item.source(),item.name(),value));
        return value;
    }
    /** Search/filter never constructs a native tooltip or a 27-slot container preview. */
    private static Search search(HubWarehouse.Item item){
        checkConnection();Search cached=SEARCH.get(item.key());if(cached!=null&&cached.source()==item.source())return cached;
        var components=new LinkedHashMap<String,JsonElement>();var names=new LinkedHashMap<String,String>();var lines=new ArrayList<Component>();
        var text=new StringBuilder();
        if(item.source()!=null){collectComponents(parse(item.source().get("metaJson")),components);collectComponents(item.source(),components);}
        for(var entry:components.entrySet()){
            String type=entry.getKey();if(Set.of("container","bundle_contents","custom_data","profile","written_book_content","writable_book_content").contains(type))continue;
            if(type.equals("enchantments")||type.equals("stored_enchantments"))readEnchantments(entry.getValue(),lines,new ItemEnchantments.Mutable(ItemEnchantments.EMPTY),names);
            String value=entry.getValue().toString();text.append(' ').append(type).append(' ').append(value,0,Math.min(value.length(),8192));
        }
        if(item.source()!=null){
            var roots=new ArrayList<JsonElement>();roots.add(parse(item.source().get("nbtJson")));var meta=parse(item.source().get("metaJson"));if(meta.isJsonObject()&&meta.getAsJsonObject().has("metadata"))roots.add(meta.getAsJsonObject().get("metadata"));
            for(var root:roots){JsonElement legacy=WarehouseComponentData.normalize(root);if(legacy.isJsonObject()){
                var object=legacy.getAsJsonObject();if(object.has("tag")&&object.get("tag").isJsonObject())object=object.getAsJsonObject("tag");
                for(var entry:object.entrySet())if(Set.of("Enchantments","StoredEnchantments","ench").contains(entry.getKey()))readEnchantments(entry.getValue(),lines,new ItemEnchantments.Mutable(ItemEnchantments.EMPTY),names);
            }}
            text.append(' ').append(dev.cloudflight.HubCloudApi.text(item.source(),"contentsText",""));
            for(var value:dev.cloudflight.HubCloudApi.array(item.source(),"shulkerContents"))if(value.isJsonObject())text.append(' ').append(dev.cloudflight.HubCloudApi.text(value.getAsJsonObject(),"displayName","")).append(' ').append(dev.cloudflight.HubCloudApi.text(value.getAsJsonObject(),"itemId",""));
        }
        for(var line:lines)text.append(' ').append(line.getString());
        var result=new Search(item.source(),text.toString(),Map.copyOf(names));if(SEARCH.size()>=8192)SEARCH.remove(SEARCH.keySet().iterator().next());SEARCH.put(item.key(),result);return result;
    }
    public static String searchText(HubWarehouse.Item item){return search(item).text();}
    public static Map<String,String> enchantments(HubWarehouse.Item item){return search(item).enchantments();}
    private static Info build(HubWarehouse.Item item) {
        ItemStack stack = WarehouseCatalog.icon(item.id());
        List<Component> extra = new ArrayList<>();
        Map<String,String> enchantments = new LinkedHashMap<>();
        Map<String, JsonElement> components = new LinkedHashMap<>();
        if (item.source() != null) {
            collectComponents(parse(item.source().get("metaJson")),components);
            collectComponents(item.source(),components);
        }
        Set<String> unsupported = new LinkedHashSet<>();
        for (var entry : components.entrySet()) {
            String type = entry.getKey(); JsonElement value = unwrap(entry.getValue());
            if (type.equals("enchantments") || type.equals("stored_enchantments")) {
                ItemEnchantments.Mutable nativeEnchantments = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                List<Component> descriptions = new ArrayList<>();
                readEnchantments(value,descriptions,nativeEnchantments,enchantments);
                stack.set(type.equals("stored_enchantments") ? DataComponents.STORED_ENCHANTMENTS : DataComponents.ENCHANTMENTS,nativeEnchantments.toImmutable());
                for (Component line : descriptions) if (line.getString().startsWith("附魔 ")) extra.add(line);
            } else if (!type.equals("container")) {
                JsonElement normalized = WarehouseComponentData.vanilla(type, value, WarehouseItemInfo::registryName);
                if (!apply(stack, type, normalized) && !apply(stack, type, WarehouseComponentData.normalize(value))) {
                    if (type.equals("custom_name") || type.equals("item_name")) {
                        String name = item.name();
                        if (!name.isBlank()) stack.set(type.equals("custom_name") ? DataComponents.CUSTOM_NAME : DataComponents.ITEM_NAME,Component.literal(name));
                    } else unsupported.add(LABELS.getOrDefault(type,type));
                }
                if (type.equals("custom_data")) unsupported.add("服务器自定义数据");
            }
        }
        if (item.source() != null) {
            JsonElement nbt = unwrap(parse(item.source().get("nbtJson")));
            JsonElement meta = parse(item.source().get("metaJson"));
            if (nbt.isJsonNull() && meta.isJsonObject()) nbt = meta.getAsJsonObject().get("metadata");
            readLegacy(nbt,stack,extra,enchantments,unsupported);
            removeComponents(stack,item.source());
            if (meta.isJsonObject()) removeComponents(stack,meta.getAsJsonObject());
        }
        WarehouseContainerContents.Preview contents = item.id().endsWith("shulker_box") || components.containsKey("container")
            ? WarehouseContainerContents.parse(item.id(),item.source()) : WarehouseContainerContents.Preview.NONE;
        if (!unsupported.isEmpty()) {
            for (String label : unsupported.stream().limit(3).toList())
                extra.add(Component.literal("附加信息：" + (label.length() > 18 ? label.substring(0,18) + "…" : label) + "（见详情）"));
            if (unsupported.size() > 3) extra.add(Component.literal("另有 " + (unsupported.size()-3) + " 项数据，可在详情查看"));
        }
        List<Component> readable = nativeTooltip(item,stack); readable.addAll(extra);
        String terms = String.join(" ",readable.stream().map(Component::getString).toList());
        if (item.source() != null && item.source().has("shulkerContents") && item.source().get("shulkerContents").isJsonArray()) {
            for (JsonElement row : item.source().getAsJsonArray("shulkerContents")) if (row.isJsonObject())
                terms += " " + dev.cloudflight.HubCloudApi.text(row.getAsJsonObject(),"displayName","") + " " + dev.cloudflight.HubCloudApi.text(row.getAsJsonObject(),"itemId","");
        }
        return new Info(stack,List.copyOf(extra),terms,Map.copyOf(enchantments),contents);
    }
    /** Ask vanilla each frame so F3+H, Shift and other normal tooltip changes stay effective. */
    public static List<Component> tooltip(HubWarehouse.Item item) {
        Info info = get(item);
        List<Component> lines = nativeTooltip(item,info.icon());
        lines.addAll(info.lines());
        if(pending(item))lines.add(Component.literal(dev.cloudflight.HubCloudApi.text(item.source(),"detailsError","详细信息按需加载中…")));
        if (info.icon().getMaxDamage() > 0) {
            int max = info.icon().getMaxDamage(), remaining = Math.max(0,max-info.icon().getDamageValue());
            Component durability = Component.translatable("item.durability",remaining,max);
            if (lines.stream().noneMatch(line -> line.getString().equals(durability.getString()))) lines.add(durability);
        }
        return lines;
    }
    public static Optional<net.minecraft.world.inventory.tooltip.TooltipComponent> tooltipImage(HubWarehouse.Item item) {
        if(pending(item))return Optional.empty();
        Info info = get(item);
        return info.contents().container() ? Optional.of(new WarehouseContainerTooltip.Data(item)) : info.icon().getTooltipImage();
    }
    private static boolean pending(HubWarehouse.Item item){return item.source()!=null&&item.source().has("detailsPending")&&item.source().get("detailsPending").getAsBoolean();}
    private static List<Component> nativeTooltip(HubWarehouse.Item item,ItemStack stack) {
        Identifier id = Identifier.tryParse(item.id());
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return new ArrayList<>(List.of(Component.literal(item.name()),Component.literal(item.id())));
        try { return new ArrayList<>(Screen.getTooltipFromItem(Minecraft.getInstance(),stack)); }
        catch (RuntimeException error) { return new ArrayList<>(List.of(Component.literal(item.name()),Component.literal("原版提示暂不可用，可查看详情"))); }
    }
    private static boolean apply(ItemStack stack,String type,JsonElement value) {
        Identifier id = Identifier.tryParse(type.contains(":") ? type : "minecraft:" + type);
        if (id == null) return false;
        var component = BuiltInRegistries.DATA_COMPONENT_TYPE.getValue(id);
        return component != null && decode(stack,component,value);
    }
    private static void removeComponents(ItemStack stack,JsonObject source) {
        for (String name : List.of("removeComponents","removedComponents")) {
            JsonElement values = source.get(name);
            if (values == null || !values.isJsonArray()) continue;
            for (JsonElement value : values.getAsJsonArray()) if (value.isJsonPrimitive()) {
                DataComponentType<?> type = null;
                if (value.getAsJsonPrimitive().isNumber()) {
                    try { type = BuiltInRegistries.DATA_COMPONENT_TYPE.get(value.getAsInt()).map(Holder::value).orElse(null); }
                    catch (RuntimeException ignored) { }
                } else {
                    String key = value.getAsString(); Identifier id = Identifier.tryParse(key.contains(":") ? key : "minecraft:" + key);
                    if (id != null) type = BuiltInRegistries.DATA_COMPONENT_TYPE.getValue(id);
                }
                if (type != null) stack.remove(type);
            }
        }
    }
    private static <T> boolean decode(ItemStack stack,DataComponentType<T> type,JsonElement value) {
        if (type.codec() == null) return false;
        try {
            var client = Minecraft.getInstance();
            var ops = client.level == null ? JsonOps.INSTANCE : client.level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            var parsed = type.codec().parse(ops,value).result();
            if (parsed.isEmpty()) return false;
            stack.set(type,parsed.get()); return true;
        } catch (RuntimeException error) { return false; }
    }
    private static String registryName(String name,Integer id) {
        var client = Minecraft.getInstance(); if (client.level == null) return null;
        if (name.equals("potion")) return client.level.registryAccess().lookupOrThrow(Registries.POTION).get(id).flatMap(Holder::unwrapKey).map(key -> key.identifier().toString()).orElse(null);
        if (name.equals("mob_effect")) return client.level.registryAccess().lookupOrThrow(Registries.MOB_EFFECT).get(id).flatMap(Holder::unwrapKey).map(key -> key.identifier().toString()).orElse(null);
        return null;
    }
    private static void collectComponents(JsonElement root,Map<String,JsonElement> out) {
        root=unwrap(root);
        if (!root.isJsonObject()) return;
        JsonElement values=root.getAsJsonObject().get("components");
        if (values==null) return;
        if (values.isJsonArray()) for (JsonElement value:values.getAsJsonArray()) {
            if (!value.isJsonObject()) continue;
            JsonObject row=value.getAsJsonObject();
            if (row.has("type")) out.put(row.get("type").getAsString().replace("minecraft:",""),row.has("data")?row.get("data"):JsonNull.INSTANCE);
        } else if (values.isJsonObject()) for (var entry:values.getAsJsonObject().entrySet()) out.put(entry.getKey().replace("minecraft:",""),entry.getValue());
    }
    private static void readEnchantments(JsonElement value,List<Component> lines,ItemEnchantments.Mutable nativeEnchantments,Map<String,String> enchantments) {
        value=unwrap(value);
        if (value.isJsonObject()) {
            JsonObject obj=value.getAsJsonObject();
            if (obj.has("enchantments")) { readEnchantments(obj.get("enchantments"),lines,nativeEnchantments,enchantments); return; }
            if (obj.has("levels")) { readEnchantments(obj.get("levels"),lines,nativeEnchantments,enchantments); return; }
            if (obj.has("id")) { enchant(obj.get("id"),integer(obj.has("level")?obj.get("level"):obj.get("lvl"),1),lines,nativeEnchantments,enchantments); return; }
            for (var entry:obj.entrySet()) if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) enchant(new JsonPrimitive(entry.getKey()),integer(entry.getValue(),1),lines,nativeEnchantments,enchantments);
        } else if (value.isJsonArray()) for (JsonElement entry:value.getAsJsonArray()) readEnchantments(entry,lines,nativeEnchantments,enchantments);
    }
    private static void enchant(JsonElement id,int level,List<Component> lines,ItemEnchantments.Mutable nativeEnchantments,Map<String,String> enchantments) {
        id = unwrap(id);
        if (!id.isJsonPrimitive()) { lines.add(Component.literal("附魔数据 · " + id)); return; }
        var client=Minecraft.getInstance();
        Holder.Reference<Enchantment> holder=null;
        if (client.level!=null) {
            var registry=client.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            if (id.isJsonPrimitive() && id.getAsJsonPrimitive().isNumber()) holder=registry.get(id.getAsInt()).orElse(null);
            else {
                Identifier key=Identifier.tryParse(id.getAsString());
                if (key!=null) holder=registry.get(key).orElse(null);
            }
        }
        if (level > 0) {
            String key = holder == null ? id.getAsString() : holder.unwrapKey().map(k -> k.identifier().toString()).orElse(id.getAsString());
            String name = holder == null ? "附魔 " + id.getAsString() : holder.value().description().getString();
            enchantments.put(key, name);
        }
        if (holder==null) lines.add(Component.literal("附魔 " + id.getAsString() + " · 等级 " + level));
        else {
            lines.add(Enchantment.getFullname(holder,level));
            if (level>=1 && level<=255) nativeEnchantments.set(holder,level);
        }
    }
    private static void readLegacy(JsonElement nbt,ItemStack stack,List<Component> extra,Map<String,String> enchantments,Set<String> unsupported) {
        nbt = WarehouseComponentData.normalize(nbt);
        if (!nbt.isJsonObject()) return;
        JsonObject root = nbt.getAsJsonObject();
        for (var entry : root.entrySet()) {
            String key = entry.getKey(); JsonElement value = entry.getValue();
            if (key.equals("Enchantments") || key.equals("StoredEnchantments")) {
                ItemEnchantments.Mutable nativeEnchantments = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                List<Component> descriptions = new ArrayList<>();
                readEnchantments(value,descriptions,nativeEnchantments,enchantments);
                stack.set(key.equals("StoredEnchantments") ? DataComponents.STORED_ENCHANTMENTS : DataComponents.ENCHANTMENTS,nativeEnchantments.toImmutable());
                for (Component line : descriptions) if (line.getString().startsWith("附魔 ")) extra.add(line);
            } else if (key.equals("Damage")) apply(stack,"damage",value);
            else if (key.equals("Unbreakable")) { if (integer(value,0) != 0) stack.set(DataComponents.UNBREAKABLE,Unit.INSTANCE); }
            else if (key.equals("display") && value.isJsonObject()) {
                JsonObject display = value.getAsJsonObject();
                if (display.has("Name")) apply(stack,"custom_name",WarehouseComponentData.parse(display.get("Name")));
                if (display.has("Lore")) apply(stack,"lore",WarehouseComponentData.vanilla("lore",display.get("Lore"),WarehouseItemInfo::registryName));
            } else if (!key.equals("BlockEntityTag") && !key.equals("Items")) unsupported.add("NBT " + key);
        }
    }
    private static JsonElement parse(JsonElement value) {
        if (value==null || value.isJsonNull()) return JsonNull.INSTANCE;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return value;
        String raw=value.getAsString().strip();
        if (raw.equals("null")) return JsonNull.INSTANCE;
        if (!raw.startsWith("{") && !raw.startsWith("[")) return value;
        try { return JsonParser.parseString(raw); } catch (JsonParseException error) { return value; }
    }
    private static JsonElement unwrap(JsonElement value) {
        if (value==null || value.isJsonNull()) return JsonNull.INSTANCE;
        if (value.isJsonObject()) {
            JsonObject obj=value.getAsJsonObject();
            if (obj.has("type") && obj.has("value") && obj.get("type").isJsonPrimitive() && Set.of("byte","short","int","long","float","double","string","list","compound","byteArray","intArray","longArray").contains(obj.get("type").getAsString())) return unwrap(obj.get("value"));
        }
        return value;
    }
    private static int integer(JsonElement value,int fallback) {
        try { return unwrap(value).getAsBigDecimal().intValueExact(); } catch (RuntimeException error) { return fallback; }
    }

}
