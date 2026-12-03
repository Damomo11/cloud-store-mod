package dev.cloudflight;

import dev.cloudflight.ui.assistant.AssistantFeature;
import dev.cloudflight.ui.assistant.AssistantRegistry;
import net.minecraft.world.item.ItemStack;

public final class AssistantRegistryTest {
    private static int checks;

    private static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError(msg);
    }

    private static AssistantFeature stub(String id, String title, String desc, String badge) {
        return new AssistantFeature() {
            @Override public String id() { return id; }
            @Override public String title() { return title; }
            @Override public String description() { return desc; }
            @Override public String statusSummary(FlightClient app) { return "ok"; }
            @Override public ItemStack icon() { return ItemStack.EMPTY; }
            @Override public String cornerBadge(FlightClient app) { return badge; }
        };
    }

    public static void main(String[] args) {
        AssistantRegistry reg = new AssistantRegistry();
        reg.register(stub("tpa", "同意传送到我", "TPA自动同意", ""));
        reg.register(stub("flight", "自动飞行", "远程三叉戟导航", "测试中"));
        reg.register(stub("custom", "自动钓鱼", "扩展测试功能", ""));

        check(reg.size() == 3, "Three features registered");
        check(reg.filter("").size() == 3, "Empty filter returns all");
        check(reg.filter("飞行").size() == 1 && "测试中".equals(reg.filter("飞行").getFirst().cornerBadge(null)), "Filter matches flight with beta badge");
        check(reg.filter("custom").size() == 1, "Filter matches feature id");
        check(reg.unregister("custom") && reg.size() == 2, "Feature can be dynamically unregistered");

        System.out.println("Passed " + checks + " extensible assistant registry checks");
    }
}
