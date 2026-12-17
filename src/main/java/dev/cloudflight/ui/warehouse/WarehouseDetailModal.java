package dev.cloudflight.ui.warehouse;

import dev.cloudflight.FlightClient;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Dual-purpose detail modal:
 * 1) Item alias editor + metadata / raw JSON inspection
 * 2) Bot receipts & craft-waiting log stream
 */
public final class WarehouseDetailModal implements ModalDialog {
    private final HubWarehouse cloud;
    private HubWarehouse.Item item; // null means Bot Receipts mode
    private String aliasInput = "";
    private int page = 0;
    private int rowsPerPage = 10;
    private List<String> lines = List.of();
    private boolean rawMode;
    private WarehouseContainerTooltip preview;
    private HubShellScreen shell;
    private int lastRevision;
    private long lastReceipt;

    private boolean previewMode() { return item != null && !rawMode && WarehouseItemInfo.get(item).contents().container(); }

    public static WarehouseDetailModal forItem(HubWarehouse cloud, HubWarehouse.Item item) {
        return new WarehouseDetailModal(cloud, item);
    }

    public static WarehouseDetailModal forReceipts(HubWarehouse cloud) {
        return new WarehouseDetailModal(cloud, null);
    }

    private WarehouseDetailModal(HubWarehouse cloud, HubWarehouse.Item item) {
        this.cloud = cloud;
        this.item = item;
    }

    @Override
    public String title() {
        return item == null ? "机器人回执与合成进度" : ("物品属性与别名 · " + item.name());
    }

    @Override
    public int preferredWidth() {
        return 480;
    }

    @Override
    public int preferredHeight() {
        return 310;
    }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        if(item!=null){var latest=cloud.itemByKey(item.key());if(latest!=null)item=latest;cloud.ensureDetails(item);}
        this.shell=shell;lastRevision=cloud.revision();lastReceipt=cloud.craftReceiptSequence();
        int contentTop = y + 8;
        if (item != null && !item.virtual() && !cloud.privateMode()) {
            shell.editBox("item-alias", "设置个人搜索别名（1-64字）", aliasInput, x + 10, contentTop, w - 96, 20, 64, v -> aliasInput = v);
            HubButton saveAlias = shell.button("保存别名", x + w - 80, contentTop, 70, 20, HubButton.Variant.PRIMARY, () -> {
                try {
                    cloud.alias(item, aliasInput);
                    aliasInput = "";
                    shell.showMessage("别名保存请求已提交", false);
                    shell.closeModal();
                } catch (Exception e) {
                    shell.showMessage(FlightClient.message(e), true);
                }
            });
            saveAlias.active = !cloud.busy();
            contentTop += 28;
        } else if (item == null && !cloud.cartCraftActive() && (!cloud.craftPending().isEmpty()||!cloud.craftProblem().isEmpty())) {
            shell.button(cloud.craftPending().isEmpty()?"清除提示":"结束本地等待", x + w - 98, contentTop, 88, 20, HubButton.Variant.DANGER, () -> {
                cloud.endCraftWait();
                shell.showMessage("已结束本地合成等待，请刷新核对库存", false);
                shell.rebuildPreservingFocus();
            });
            contentTop += 26;
        }

        int listH = Math.max(40, (y + h - 32) - contentTop);
        rowsPerPage = Math.max(1, listH / 12);
        if (previewMode()) {
            preview = new WarehouseContainerTooltip(item); lines = List.of();
        } else lines = buildLines(shell.fontRenderer(), w - 24);
        int pageCount = Math.max(1, (lines.size() + rowsPerPage - 1) / rowsPerPage);
        page = Math.max(0, Math.min(page, pageCount - 1));

        int fy = y + h - 26;
        boolean tight = w < 340;
        int copyW = tight ? 50 : 74;
        shell.button(tight ? "复制" : "复制全文", x + 10, fy, copyW, 20, HubButton.Variant.SECONDARY, () -> {
            shell.setClipboard(rawText());
            shell.showMessage("已复制到剪贴板", false);
        });
        if (item != null && WarehouseItemInfo.get(item).contents().container()) {
            int rawW = tight ? 54 : 78;
            shell.button(rawMode ? (tight ? "预览" : "内容预览") : (tight ? "原始" : "原始数据"), x + 14 + copyW, fy, rawW, 20, HubButton.Variant.GHOST, () -> {
                rawMode = !rawMode; page = 0; shell.rebuildPreservingFocus();
            });
        }
        if (pageCount > 1) {
            int navW = tight ? 24 : 54;
            int gap = tight ? 34 : 16;
            HubButton prev = shell.button(tight ? "‹" : "上一页", x + w - 10 - navW * 2 - gap, fy, navW, 20, HubButton.Variant.GHOST, () -> { page--; shell.rebuildPreservingFocus(); });
            prev.active = page > 0;
            HubButton next = shell.button(tight ? "›" : "下一页", x + w - 10 - navW, fy, navW, 20, HubButton.Variant.GHOST, () -> { page++; shell.rebuildPreservingFocus(); });
            next.active = page + 1 < pageCount;
        }
    }

    private String rawText() {
        if (item != null) {
            if (item.virtual()) return item.name() + "\n" + item.id() + "\n库存: 0（本地 Minecraft 注册物品，可直接发起云端合成）";
            String properties = String.join("\n", WarehouseItemInfo.tooltip(item).stream().map(net.minecraft.network.chat.Component::getString).toList());
            return item.name() + "\n" + item.id() + "\n" + properties + "\n\n原始物品数据\n" + cloud.describeJson(item);
        }
        List<String> out = new ArrayList<>();
        if(!cloud.craftProblem().isEmpty()){out.add("合成异常："+cloud.craftProblem());out.add(dev.cloudflight.HubCraftReply.advice(dev.cloudflight.HubCraftReply.kind(cloud.craftProblem())));}
        if (!cloud.craftPending().isEmpty()) out.add("等待合成回执：" + cloud.craftPending());
        out.addAll(cloud.replies());
        if (out.isEmpty()) out.add("暂无机器人私聊回执记录。");
        return String.join("\n", out);
    }
    @Override public void tick(){
        if(lastRevision!=cloud.revision()){
            if(lastReceipt!=cloud.craftReceiptSequence()&&!cloud.craftProblem().isEmpty())page=0;
            shell.rebuildPreservingFocus();
        }
    }

    private List<String> buildLines(Font font, int maxW) {
        List<String> wrapped = new ArrayList<>();
        for (String line : rawText().split("\n")) {
            if (line.isEmpty()) {
                wrapped.add("");
                continue;
            }
            String rest = line;
            while (!rest.isEmpty()) {
                String part = font.plainSubstrByWidth(rest, Math.max(40, maxW));
                if (part.isEmpty()) break;
                wrapped.add(part);
                rest = rest.substring(part.length());
            }
        }
        return wrapped;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        int contentTop = y + 8;
        if (item != null && !item.virtual() && !cloud.privateMode()) {
            contentTop += 28;
        } else if (item == null && (!cloud.craftPending().isEmpty()||!cloud.craftProblem().isEmpty())) {
            HubTheme.text(g, font, (cloud.craftProblem().isEmpty()?"等待回执："+cloud.craftPending():"合成异常，详见下方回执"), x + 10, contentTop + 6, w - 116, HubTheme.WARN);
            contentTop += 26;
        }
        int boxH = Math.max(30, (y + h - 34) - contentTop);
        HubTheme.panel(g, x + 10, contentTop, w - 20, boxH, HubTheme.INPUT_BG, HubTheme.BORDER_SUBTLE);
        if (previewMode()) {
            var contents = WarehouseItemInfo.get(item).contents();
            HubTheme.text(g,font,contents.summary(),x + 18,contentTop + 8,w - 36,HubTheme.TEXT);
            if (!contents.known()) return;
            int cell = Math.max(16,Math.min(24,(w - 36) / 9));
            int gridX = x + (w - cell * 9) / 2, gridY = contentTop + 25;
            preview.drawGrid(g,font,gridX,gridY,cell);
            HubTheme.text(g,font,contents.incomplete() ? "部分内容无法解析，请查看原始数据" : "内容按单盒展示，悬停格内物品可查看属性",x + 18,gridY + cell * 3 + 9,w - 36,HubTheme.MUTED);
            preview.hovered(mx,my,gridX,gridY,cell).ifPresent(slot -> {
                List<net.minecraft.network.chat.Component> tooltip = new ArrayList<>(WarehouseItemInfo.tooltip(preview.item(slot)));
                tooltip.add(net.minecraft.network.chat.Component.literal("数量：" + slot.count() + " 件"));
                g.setTooltipForNextFrame(font,tooltip,WarehouseItemInfo.tooltipImage(preview.item(slot)),mx,my);
            });
            return;
        }
        int start = page * rowsPerPage;
        for (int i = 0; i < rowsPerPage && start + i < lines.size(); i++) {
            HubTheme.text(g, font, lines.get(start + i), x + 14, contentTop + 4 + i * 12, w - 28, HubTheme.TEXT);
        }
        int pageCount = Math.max(1, (lines.size() + rowsPerPage - 1) / rowsPerPage);
        if (pageCount > 1) {
            boolean tight = w < 340;
            int centerX = tight ? (x + w - 10 - 24 - 17) : (x + w - 10 - 54 - 8);
            HubTheme.textCenter(g, font, (page + 1) + "/" + pageCount, centerX, y + h - 20, HubTheme.MUTED);
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        int pageCount = Math.max(1, (lines.size() + rowsPerPage - 1) / rowsPerPage);
        if (pageCount <= 1 || vertical == 0) return false;
        page = Math.clamp(page + (vertical < 0 ? 1 : -1), 0, pageCount - 1);
        return true;
    }
}
