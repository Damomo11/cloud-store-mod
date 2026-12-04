package dev.cloudflight.ui.warehouse;

import dev.cloudflight.FlightClient;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** An explicit reminder, never an automatic stock monitor or repeated group message. */
public final class RestockReminderModal implements ModalDialog {
    private final HubWarehouse cloud;
    private final String itemId, name, itemKey, source;
    private final String requestId = UUID.randomUUID().toString();
    private String quantity, error = "";
    private boolean submitted;
    private HubShellScreen shell;
    private HubButton sendButton;
    private final BiConsumer<String,Long> onSent;
    private final Runnable back;

    public RestockReminderModal(HubWarehouse cloud, String itemId, String name, String itemKey, Long amount, String source) {
        this(cloud,itemId,name,itemKey,amount,source,null,null);
    }
    public RestockReminderModal(HubWarehouse cloud,String itemId,String name,String itemKey,Long amount,String source,BiConsumer<String,Long> onSent,Runnable back) {
        this.cloud = cloud; this.itemId = itemId; this.name = name; this.itemKey = itemKey; this.source = source;
        this.onSent=onSent;this.back=back;
        quantity = amount == null ? "" : amount.toString();
    }
    @Override public String title() { return "提醒补货 · " + name; }
    @Override public int preferredWidth() { return 410; }
    @Override public int preferredHeight() { return 238; }
    @Override public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        var input = shell.editBox("restock-amount", "缺少数量，可留空", quantity, x + 14, y + 65, w - 28, 22, 10, value -> quantity = value);
        input.setEditable(!submitted);
        sendButton = shell.button(submitted ? "正在发送…" : "发送补货提醒", x + w - 130, y + h - 29, 116, 21, HubButton.Variant.PRIMARY, () -> {
            try {
                String raw = quantity.strip();
                if (!raw.isEmpty() && !raw.matches("[0-9]+")) throw new IllegalArgumentException("数量请填写整数，或留空");
                Long amount = raw.isEmpty() ? null : Long.valueOf(raw);
                cloud.remindRestock(itemId, name, itemKey, amount, source, requestId,()->{if(onSent!=null)onSent.accept(requestId,amount);});
                submitted = true; error = ""; shell.rebuildPreservingFocus();
            } catch (RuntimeException problem) { error = FlightClient.message(problem); shell.rebuildPreservingFocus(); }
        });
        sendButton.active = !submitted && cloud.loggedIn() && !cloud.busy();
        shell.button(submitted ? "关闭" : "取消", x + 14, y + h - 29, 60, 21, HubButton.Variant.GHOST, ()->{if(back==null)shell.closeModal();else back.run();});
    }
    @Override public void tick() {
        if (!submitted) { if (sendButton != null) sendButton.active = cloud.loggedIn() && !cloud.busy(); return; }
        if (cloud.restockSent(requestId)) {
            shell.showMessage("补货提醒已发送至 QQ 群 1036983671", false);if(back==null)shell.closeModal();else back.run();
        } else if (!cloud.busy()) {
            submitted = false; error = cloud.status(); shell.rebuildPreservingFocus();
        }
    }
    @Override public void render(GuiGraphicsExtractor g, int mx, int my, float tick, int x, int y, int w, int h) {
        var font = shell.fontRenderer();
        HubTheme.text(g, font, "物品：" + name, x + 14, y + 10, w - 28, HubTheme.TEXT);
        HubTheme.text(g, font, itemId, x + 14, y + 27, w - 28, HubTheme.MUTED);
        HubTheme.text(g, font, "缺少数量（件，可选）", x + 14, y + 48, w - 28, HubTheme.TEXT);
        HubTheme.text(g, font, "发送至 QQ 群 1036983671 · 玩家 " + cloud.selfName(), x + 14, y + 100, w - 28, HubTheme.ACCENT);
        HubTheme.text(g, font, "留空时显示“数量未填写”，不会自动估算或重复发送。", x + 14, y + 118, w - 28, HubTheme.MUTED);
        if (!error.isEmpty()) HubTheme.text(g, font, error, x + 14, y + 139, w - 28, HubTheme.WARN);
    }
}
