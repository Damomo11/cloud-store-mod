package dev.cloudflight.ui.shell;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Primary top-bar navigation sections of Muyu TSL Hub. */
public enum NavTab {
    WAREHOUSE("云端仓库", Items.CHEST),
    BUILDING("自动建造", Items.SCAFFOLDING),
    ASSISTANT("日常助手", Items.ENDER_PEARL),
    MODS("插件管理", Items.ANVIL),
    ADMIN("管理台", Items.COMMAND_BLOCK),
    SETTINGS("设置与更新", Items.COMPARATOR);

    private final String label;
    private final net.minecraft.world.item.Item iconItem;

    NavTab(String label, net.minecraft.world.item.Item iconItem) {
        this.label = label;
        this.iconItem = iconItem;
    }

    public String label() {
        return label;
    }

    public ItemStack icon() {
        return new ItemStack(iconItem);
    }
}
