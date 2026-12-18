package dev.cloudflight.ui.warehouse;

import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Single picker for personal, organization and platform warehouses. */
public final class WarehousePickerModal implements ModalDialog {
    private final HubWarehouse cloud;
    private HubShellScreen shell;
    private boolean blocked;
    private int page = 0;
    private int rowsPerPage = 6;
    private List<HubWarehouse.OwnerOption> options = List.of();

    public WarehousePickerModal(HubWarehouse cloud) {
        this.cloud = cloud;
    }

    @Override
    public String title() {
        return "选择仓库";
    }

    @Override
    public int preferredWidth() {
        return 360;
    }

    @Override
    public int preferredHeight() {
        return 260;
    }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        options = cloud.ownerOptions();
        blocked = cloud.cartCraftActive() || cloud.busy();
        rowsPerPage = Math.max(1, (h - 48) / 28);
        int pageCount = Math.max(1, (options.size() + rowsPerPage - 1) / rowsPerPage);
        page = Math.max(0, Math.min(page, pageCount - 1));

        int start = page * rowsPerPage;
        for (int i = 0; i < rowsPerPage && start + i < options.size(); i++) {
            HubWarehouse.OwnerOption opt = options.get(start + i);
            int ry = y + 10 + i * 28;
            boolean current = opt.platform() ? cloud.privateMode() : !cloud.privateMode() && opt.uuid().equals(cloud.owner());
            HubButton pick = shell.button(
                opt.label(),
                x + 10,
                ry,
                w - 20,
                24,
                current ? HubButton.Variant.PRIMARY : HubButton.Variant.SECONDARY,
                () -> {
                    try {
                        cloud.chooseWarehouse(opt);
                        shell.closeModal();
                    } catch (Exception e) {
                        shell.showMessage(dev.cloudflight.FlightClient.message(e), true);
                    }
                }
            );
            pick.icon(new ItemStack(opt.platform() ? Items.BARREL : Items.SHULKER_BOX));
            pick.active = !blocked;
            if (opt.platform()) {
                pick.badge("平台仓库", HubTheme.ACCENT_BG, HubTheme.ACCENT);
                pick.tooltip("Muyuoa · 所有登录玩家共用库存。存入后其他人也可取用。仅限本人收货。");
            } else if (opt.uuid().isEmpty()) {
                pick.tooltip("登录云仓，查看可用的个人与组织仓库");
            } else if (opt.isDefault()) {
                pick.badge("默认", HubTheme.SUCCESS_BG, HubTheme.SUCCESS);
            } else if (current) {
                pick.badge("当前", HubTheme.CARD_ALT, HubTheme.ACCENT);
            }
        }

        int fy = y + h - 28;
        if (!cloud.privateMode() && !cloud.owner().isEmpty() && !cloud.owner().equals(cloud.defaultOwner())) {
            shell.button("将当前仓库设为默认", x + 10, fy, 136, 20, HubButton.Variant.SECONDARY, () -> {
                try {
                    cloud.makeDefault();
                    shell.showMessage("已请求将当前仓库设为默认", false);
                    shell.closeModal();
                } catch (Exception e) {
                    shell.showMessage(dev.cloudflight.FlightClient.message(e), true);
                }
            });
        }
        if (pageCount > 1) {
            HubButton prev = shell.button("‹", x + w - 94, fy, 24, 20, HubButton.Variant.GHOST, () -> { page--; shell.rebuildPreservingFocus(); });
            prev.active = page > 0;
            HubButton next = shell.button("›", x + w - 34, fy, 24, 20, HubButton.Variant.GHOST, () -> { page++; shell.rebuildPreservingFocus(); });
            next.active = page + 1 < pageCount;
        }
    }

    @Override
    public void tick() {
        if (blocked != (cloud.cartCraftActive() || cloud.busy()) || !options.equals(cloud.ownerOptions()))
            shell.rebuildPreservingFocus();
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        if (options.isEmpty()) {
            HubTheme.text(g, net.minecraft.client.Minecraft.getInstance().font, "当前账户暂无可切换的仓库", x + 12, y + 16, w - 24, HubTheme.MUTED);
        }
        int pageCount = Math.max(1, (options.size() + rowsPerPage - 1) / rowsPerPage);
        if (pageCount > 1) {
            HubTheme.textCenter(g, net.minecraft.client.Minecraft.getInstance().font, (page + 1) + "/" + pageCount, x + w - 52, y + h - 22, HubTheme.MUTED);
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        int pageCount = Math.max(1, (options.size() + rowsPerPage - 1) / rowsPerPage);
        if (pageCount <= 1 || vertical == 0) return false;
        int next = Math.clamp(page + (vertical < 0 ? 1 : -1), 0, pageCount - 1);
        if (next != page) { page = next; shell.rebuildPreservingFocus(); }
        return true;
    }
}
