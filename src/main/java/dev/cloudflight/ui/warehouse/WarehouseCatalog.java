package dev.cloudflight.ui.warehouse;

import dev.cloudflight.HubWarehouse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Builds creative categories and merges real cloud inventory with zero-stock Minecraft items
 * so players can browse, search, and craft any Minecraft item directly from the warehouse UI.
 */
public final class WarehouseCatalog {
    public record Category(String key, String name, ItemStack icon, Set<Item> contents) {}

    private List<Category> categories = List.of();
    private List<HubWarehouse.Item> allMinecraftZeroItems = List.of();
    private static Object cachedConnection,cachedLanguage;
    private static List<Category> cachedCategories=List.of();
    private static List<HubWarehouse.Item> cachedZeros=List.of();

    public void ensureLoaded() {
        Minecraft client = Minecraft.getInstance();
        Object language=net.minecraft.locale.Language.getInstance();
        if(cachedConnection==client.getConnection()&&cachedLanguage==language&&!cachedCategories.isEmpty()){
            categories=cachedCategories;allMinecraftZeroItems=cachedZeros;return;
        }

        List<Category> cats = new ArrayList<>();
        cats.add(new Category("all", "全部物品", new ItemStack(Items.COMPASS), Set.of()));
        cats.add(new Category("favorites", "收藏", new ItemStack(Items.NETHER_STAR), Set.of()));

        if (client.level != null) {
            CreativeModeTabs.tryRebuildTabContents(client.level.enabledFeatures(), false, client.level.registryAccess());
        }
        for (CreativeModeTab tab : CreativeModeTabs.tabs()) {
            if (tab.getType() != CreativeModeTab.Type.CATEGORY || tab.getDisplayItems().isEmpty()) continue;
            Set<Item> contents = new HashSet<>();
            for (ItemStack stack : tab.getDisplayItems()) contents.add(stack.getItem());
            Identifier tabId = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
            if (tabId != null) {
                cats.add(new Category(tabId.toString(), tab.getDisplayName().getString(), tab.getIconItem().copy(), Set.copyOf(contents)));
            }
        }
        cats.add(new Category("boxes", "完整潜影盒", new ItemStack(Items.SHULKER_BOX), Set.of()));
        categories = List.copyOf(cats);

        List<HubWarehouse.Item> zeros = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == Items.AIR) continue;
            Identifier id = BuiltInRegistries.ITEM.getKey(item);
            if (id == null) continue;
            String idStr = id.toString();
            String displayName = new ItemStack(item).getHoverName().getString();
            zeros.add(new HubWarehouse.Item("zero:" + idStr, idStr, displayName, "", 0L, 0L, null));
        }
        allMinecraftZeroItems = List.copyOf(zeros);
        cachedConnection=client.getConnection();cachedLanguage=language;cachedCategories=categories;cachedZeros=allMinecraftZeroItems;
    }

    public List<Category> categories() {
        ensureLoaded();
        return categories;
    }

    public Category category(String key) {
        ensureLoaded();
        for (Category c : categories) if (c.key().equals(key)) return c;
        return categories.getFirst();
    }

    public List<HubWarehouse.Item> mergedItems(List<HubWarehouse.Item> cloudItems, boolean expandBoxes, String categoryKey, boolean includeZeroStock) {
        ensureLoaded();
        List<HubWarehouse.Item> base;
        if (expandBoxes && !"boxes".equals(categoryKey)) {
            base = cloudItems.stream().filter(item -> !item.id().endsWith("shulker_box")).toList();
        } else {
            base = cloudItems.stream()
                .filter(item -> item.loose() > 0)
                .map(item -> new HubWarehouse.Item(item.key(), item.id(), item.name(), item.detail(), item.loose(), 0L, item.source()))
                .toList();
        }

        if (!includeZeroStock) return base;

        Set<String> presentIds = new HashSet<>();
        for (HubWarehouse.Item item : base) presentIds.add(item.id());

        List<HubWarehouse.Item> combined = new ArrayList<>(base.size() + allMinecraftZeroItems.size());
        combined.addAll(base);
        for (HubWarehouse.Item zero : allMinecraftZeroItems) {
            if (presentIds.contains(zero.id())) continue;
            if (expandBoxes && !"boxes".equals(categoryKey) && zero.id().endsWith("shulker_box")) continue;
            combined.add(zero);
        }
        return combined;
    }

    public static ItemStack icon(String id) {
        Identifier key = Identifier.tryParse(id);
        if (key != null && BuiltInRegistries.ITEM.containsKey(key)) {
            return new ItemStack(BuiltInRegistries.ITEM.getValue(key));
        }
        return new ItemStack(Items.BARRIER);
    }

    public static int maxStackSize(String id) {
        ItemStack stack = icon(id);
        return WarehouseQuantity.clampStackSize(stack.getMaxStackSize());
    }
}
