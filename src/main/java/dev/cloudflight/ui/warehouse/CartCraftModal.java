package dev.cloudflight.ui.warehouse;

import dev.cloudflight.FlightClient;
import dev.cloudflight.HubCartCraft;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class CartCraftModal implements ModalDialog {
    private final HubWarehouse cloud;
    private HubCartCraft job;
    private HubShellScreen shell;
    private List<HubCartCraft.Line> lines = List.of();
    private int first, visible, revision;
    private String error = "";
    private boolean active, preview, done;

    CartCraftModal(HubWarehouse cloud, HubCartCraft job) {
        this.cloud = cloud;
        this.job = job;
    }

    @Override public String title() { return "清单合成 · " + cloud.ownerLabel(); }
    @Override public int preferredWidth() { return 488; }
    @Override public int preferredHeight() { return 310; }

    @Override public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        revision = cloud.revision();
        active = job.active();
        preview = job.preview();
        done = job.done();
        lines = job.lines();
        visible = Math.max(1,(h - 102) / 16);
        first = Math.clamp(first,0,Math.max(0,lines.size()-visible));
        int half = (w - 24) / 2;
        for (boolean all : new boolean[]{false,true}) {
            var mode = shell.button(all ? "按清单全量" : "只补缺口", x + 10 + (all ? half + 4 : 0), y + 5, half, 19,
                job.full() == all ? HubButton.Variant.TAB_ACTIVE : HubButton.Variant.GHOST, () -> {
                    job.mode(all);
                    first = 0;
                    shell.rebuildPreservingFocus();
                });
            mode.active = preview;
            mode.tooltip(all ? "即使已有库存，也按清单件数另行合成。实际产出按配方批次取整。" : "按最新取货预览只补库存不足的部分。已有库存不会重复合成。");
        }
        int by = y + h - 26;
        shell.button("关闭",x + 10,by,48,19,HubButton.Variant.GHOST,shell::closeModal)
            .tooltip("关闭窗口不影响已确认的合成队列");
        if (lines.size() > visible && w >= 254) {
            shell.button("‹",x + 62,by,20,19,HubButton.Variant.GHOST,() -> scroll(-visible)).active = first > 0;
            shell.button("›",x + 85,by,20,19,HubButton.Variant.GHOST,() -> scroll(visible)).active = first + visible < lines.size();
        }
        int aw = Math.min(116,w - 74);
        String label = active ? "停止后续合成" : done ? "重新预览" : "确认合成";
        HubButton action = shell.button(label,x + w - 10 - aw,by,aw,19,
            active ? HubButton.Variant.DANGER : HubButton.Variant.PRIMARY, () -> {
                error = "";
                try {
                    if (job.active()) job.stop();
                    else if (job.done()) { job = cloud.prepareCartCraft(); first = 0; }
                    else job.start();
                } catch (RuntimeException e) { error = FlightClient.message(e); }
                shell.rebuildPreservingFocus();
            });
        action.active = active || done || preview && lines.stream().anyMatch(line -> line.amount() > 0);
        action.tooltip(active ? "停止发送下一项，已发送的任务仍由机器人处理" : "合成后保留清单，不会自动取货或代取");
    }

    private void scroll(int amount) {
        first += amount;
        shell.rebuildPreservingFocus();
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (vertical == 0 || lines.size() <= visible) return false;
        scroll(vertical < 0 ? 1 : -1);
        return true;
    }

    @Override public void tick() {
        if (revision != cloud.revision() || preview != job.preview() || active != job.active() || done != job.done())
            shell.rebuildPreservingFocus();
    }

    @Override public void render(GuiGraphicsExtractor g, int mx, int my, float tick, int x, int y, int w, int h) {
        var font = shell.fontRenderer();
        boolean narrow = w < 320;
        int amountX = x + (narrow ? w / 2 : w * 2 / 3);
        int countX = x + w / 3;
        long targets = lines.stream().filter(line -> line.amount() > 0).count();
        String summary = preview ? "预计提交 " + targets + " 种" : "本次已核实 " + job.completed() + " 种";
        if (lines.size() > visible) summary += " · " + (first + 1) + "–" + Math.min(first + visible,lines.size()) + "/" + lines.size();
        HubTheme.text(g,font,summary + (job.full() ? " · 另行合成，不扣库存" : " · 逐项复核库存"),x + 10,y + 29,w - 20,HubTheme.ACCENT);
        HubTheme.text(g,font,"物品",x + 10,y + 45,w / 3 - 12,HubTheme.MUTED);
        if (!narrow) HubTheme.text(g,font,"需求 / 可取",countX,y + 45,w / 3 - 5,HubTheme.MUTED);
        HubTheme.text(g,font,"合成件数 / 状态",amountX,y + 45,x + w - 10 - amountX,HubTheme.MUTED);
        for (int i = first; i < Math.min(lines.size(),first + visible); i++) {
            var row = lines.get(i);
            int ry = y + 60 + (i - first) * 16;
            HubTheme.text(g,font,row.name(),x + 10,ry,(narrow ? amountX : countX) - x - 14,HubTheme.TEXT);
            if (!narrow) HubTheme.text(g,font,row.wanted() + " / " + row.available(),countX,ry,amountX - countX - 5,HubTheme.TEXT);
            HubTheme.text(g,font,row.amount() > 0 ? "×" + row.amount() : row.note(),amountX,ry,x + w - 10 - amountX,
                row.amount() > 0 ? HubTheme.ACCENT : row.note().equals("已核实") || row.note().equals("库存足够") ? HubTheme.MUTED : HubTheme.WARN);
            if (mx >= x + 8 && mx < x + w - 8 && my >= ry - 3 && my < ry + 13) {
                List<Component> tip = List.of(Component.literal(row.name() + " · " + row.id()),
                        Component.literal("清单需求 " + row.wanted() + " 件，当前可取 " + row.available() + " 件"),
                        Component.literal(row.amount() > 0 ? "计划另行合成 " + row.amount() + " 件" : row.note()));
                g.setTooltipForNextFrame(font,tip,java.util.Optional.empty(),mx,my);
            }
        }
        HubTheme.text(g,font,error.isEmpty() ? job.status() : error,x + 10,y + h - 41,w - 20,
            error.isEmpty() && !done ? HubTheme.TEXT : HubTheme.WARN);
    }
}
