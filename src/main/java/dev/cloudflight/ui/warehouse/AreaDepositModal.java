package dev.cloudflight.ui.warehouse;

import dev.cloudflight.FlightClient;
import dev.cloudflight.WarehouseArea;
import dev.cloudflight.WarehouseArea.Corner;
import dev.cloudflight.WarehouseArea.Region;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import java.util.ArrayList;
import java.util.Collection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;

/** Reading the optional selection never loads a schematic or starts the printer. */
final class AreaDepositModal implements ModalDialog {
    static final String HELP = "读取投影模组当前选区，机器人自行寻路，搬空能打开的箱子、陷阱箱、木桶和已放置的潜影盒。\n"
        + "请站在选区外 20 格内。每趟回仓后会再次传送到你身边。\n"
        + "漏斗补进来的物品也会搬走，直到清空或点击「停止搬运」。开始前需再次确认。";
    private final WarehouseArea area;
    private final String world;
    private WarehouseArea.Approval approval;
    private String error = "";
    private HubButton confirm;
    private int index;

    private AreaDepositModal(WarehouseArea area, String world) {
        this.area = area;
        this.world = world;
    }

    private static Corner corner(Object pos) {
        if (!(pos instanceof BlockPos p)) throw new IllegalArgumentException("子区域尚未设置两个角点，请先完成选区");
        return new Corner(p.getX(),p.getY(),p.getZ());
    }

    static WarehouseArea read(Object selected, String dimension) throws ReflectiveOperationException {
        if (selected == null) throw new IllegalArgumentException("请先在投影模组中选定区域");
        var boxes = (Collection<?>) selected.getClass().getMethod("getAllSubRegionBoxes").invoke(selected);
        var regions = new ArrayList<Region>();
        for (Object box : boxes) {
            var type = box.getClass();
            regions.add(Region.between(corner(type.getMethod("getPos1").invoke(box)),corner(type.getMethod("getPos2").invoke(box))));
        }
        return new WarehouseArea(dimension,regions);
    }

    private static WarehouseArea selection(FlightClient app) {
        try {
            var data = Class.forName("fi.dy.masa.litematica.data.DataManager");
            var manager = data.getMethod("getSelectionManager").invoke(null);
            return read(manager.getClass().getMethod("getCurrentSelection").invoke(manager),app.dimension());
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException("选取存货需要安装投影模组 Litematica，无需打印机");
        } catch (ReflectiveOperationException | LinkageError | ClassCastException invalid) {
            throw new IllegalStateException("无法读取投影选区，请检查投影模组版本和两个角点");
        }
    }

    private static boolean inRange(FlightClient app, WarehouseArea area) {
        return Minecraft.getInstance().player != null && area.inRange(app.dimension(),app.position());
    }

    static void open(HubShellScreen shell) throws Exception {
        var app = shell.app();
        var area = selection(app);
        if (!inRange(app,area)) throw new IllegalStateException("请站在所有选区外，离最近边界不超过 20 格");
        var modal = new AreaDepositModal(area,app.dimensionLabel());
        app.warehouse().previewArea(area, ready -> modal.approval = ready, reason -> modal.error = reason);
        shell.openModal(modal);
    }

    @Override public String title() { return "选取存货 · 确认搬运范围"; }
    @Override public int preferredWidth() { return 392; }
    @Override public int preferredHeight() { return 204; }

    @Override public void init(HubShellScreen shell, int x, int y, int w, int h) {
        if (area.boxes().size() > 1) {
            shell.button("‹",x+w-55,y+4,19,16,HubButton.Variant.GHOST,() -> index = Math.floorMod(index-1,area.boxes().size()));
            shell.button("›",x+w-32,y+4,19,16,HubButton.Variant.GHOST,() -> index = (index+1)%area.boxes().size());
        }
        int bottom = y+h-27;
        shell.button("取消",x+11,bottom,54,19,HubButton.Variant.SECONDARY,shell::closeModal);
        confirm = shell.button("确认持续搬运",x+w-113,bottom,102,19,HubButton.Variant.DANGER,() -> {
            try {
                FlightClient app = shell.app();
                WarehouseArea frozen = area;
                app.warehouse().confirmArea(approval,selection(app),() -> inRange(app,frozen));
                shell.closeModal();
            } catch (Exception e) {
                error = FlightClient.message(e);
                confirm.active = false;
            }
        });
        confirm.tooltip("确认你有权搬走全部所选物品，包括持续补入的货物。存入后所有共享仓用户都能取用。");
        tick();
    }

    @Override public void tick() {
        if (confirm != null) confirm.active = approval != null && error.isEmpty();
    }

    @Override public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        var font = Minecraft.getInstance().font;
        int left = x+12, width = w-24;
        int line = Math.min(17,(h-35)/7);
        int top = y+8;
        Region region = area.boxes().get(index);
        HubTheme.text(g,font,world+" · 子区域 "+(index+1)+" / "+area.boxes().size()+" · 全部搬运",left,top,width-48,HubTheme.ACCENT);
        HubTheme.text(g,font,region.min()+"  →  "+region.max(),left,top+line,width,HubTheme.TEXT);
        int alert = top+line*2;
        HubTheme.panel(g,x+8,alert-3,w-16,line*2+4,HubTheme.WARN_BG,HubTheme.WARN_BORDER);
        HubTheme.text(g,font,"漏斗持续补货时，上层仓库也可能被搬空。",left,alert,width,HubTheme.WARN);
        HubTheme.text(g,font,"搬到清空为止，可随时点「停止搬运」。",left,alert+line,width,HubTheme.WARN);
        HubTheme.text(g,font,"请在选区外 20 格内等候，每趟自动传送到你身边。",left,top+line*4+3,width,HubTheme.TEXT);
        HubTheme.text(g,font,"仅搬可打开的容器，跨界大箱跳过。不开挖，不拆箱。",left,top+line*5+3,width,HubTheme.MUTED);
        String state = !error.isEmpty() ? error : approval == null ? "正在核对选区…" : "请确认有权搬运，存入后所有共享仓用户都可取用。";
        HubTheme.text(g,font,state,left,top+line*6+3,width,error.isEmpty()?HubTheme.ACCENT:HubTheme.DANGER);
    }
}
