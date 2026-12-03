package dev.cloudflight.ui.warehouse;

import dev.cloudflight.HubItemSearch;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubSessionState;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Filter real enchantment components, independently of custom names and lore. */
public final class WarehouseEnchantmentModal implements ModalDialog {
    private record Option(String key, String label, int count) {}
    private final HubSessionState state;
    private final List<Option> options = new ArrayList<>();
    private List<Option> visible = List.of();
    private String query = "";
    private int page, rows;
    private HubShellScreen shell;

    public WarehouseEnchantmentModal(HubWarehouse cloud, HubSessionState state) {
        this.state = state;
        Map<String,String> names = new LinkedHashMap<>();
        Map<String,Integer> counts = new HashMap<>();
        int enchanted = 0;
        for (var item : cloud.items()) {
            var enchantments = WarehouseItemInfo.get(item).enchantments();
            if (!enchantments.isEmpty()) enchanted++;
            for (var entry : enchantments.entrySet()) {
                names.put(entry.getKey(), entry.getValue()); counts.merge(entry.getKey(), 1, Integer::sum);
            }
        }
        options.add(new Option("", "全部物品", cloud.items().size()));
        options.add(new Option("any", "仅有附魔", enchanted));
        options.add(new Option("none", "没有附魔", cloud.items().size() - enchanted));
        names.entrySet().stream().sorted(Map.Entry.comparingByValue()).forEach(entry ->
            options.add(new Option(entry.getKey(), entry.getValue(), counts.get(entry.getKey()))));
    }
    @Override public String title() { return "按附魔筛选 · 附魔书与装备"; }
    @Override public int preferredWidth() { return 380; }
    @Override public int preferredHeight() { return 310; }
    @Override public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        shell.editBox("enchantment-search", "搜索附魔名称 / 拼音 / ID", query, x + 10, y + 8, w - 20, 20, 80, value -> {
            query = value; page = 0; shell.rebuildPreservingFocus();
        });
        String needle = query.strip().toLowerCase(Locale.ROOT);
        visible = options.stream().filter(option -> HubItemSearch.terms(option.label() + " " + option.key()).contains(needle)).toList();
        rows = Math.max(1, (h - 70) / 26);
        int pages = Math.max(1, (visible.size() + rows - 1) / rows);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = page * rows; i < Math.min(visible.size(), (page + 1) * rows); i++) {
            Option option = visible.get(i);
            HubButton pick = shell.button(option.label(), x + 10, y + 36 + (i - page * rows) * 26, w - 20, 23,
                option.key().equals(state.warehouseEnchantment) ? HubButton.Variant.PRIMARY : HubButton.Variant.SECONDARY,
                () -> select(option));
            pick.badge(option.count() + " 种", HubTheme.CARD_ALT, HubTheme.MUTED);
            pick.tooltip(option.key().isEmpty() || option.key().equals("any") || option.key().equals("none")
                ? option.label() : option.key() + "\n匹配该附魔的所有等级，可叠加物品搜索及分类");
        }
        int by = y + h - 27;
        shell.button("清除筛选", x + 10, by, 76, 20, HubButton.Variant.GHOST, () -> select(options.get(0)));
        HubButton previous = shell.button("‹", x + w - 88, by, 24, 20, HubButton.Variant.GHOST, () -> { page--; shell.rebuildPreservingFocus(); });
        previous.active = page > 0;
        HubButton next = shell.button("›", x + w - 34, by, 24, 20, HubButton.Variant.GHOST, () -> { page++; shell.rebuildPreservingFocus(); });
        next.active = page + 1 < pages;
    }
    private void select(Option option) {
        state.warehouseEnchantment = option.key();
        state.warehouseEnchantmentLabel = option.key().isEmpty() ? "全部" : option.label();
        state.warehouseScrollY = 0; shell.closeModal();
    }
    @Override public void render(GuiGraphicsExtractor g, int mx, int my, float tick, int x, int y, int w, int h) {
        if (visible.isEmpty()) HubTheme.text(g, shell.fontRenderer(), "没有匹配的附魔", x + 14, y + 48, w - 28, HubTheme.MUTED);
        int pages = Math.max(1, (visible.size() + rows - 1) / rows);
        HubTheme.textCenter(g, shell.fontRenderer(), (page + 1) + "/" + pages, x + w - 49, y + h - 20, HubTheme.MUTED);
    }
}
