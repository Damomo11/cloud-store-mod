package dev.cloudflight.ui.warehouse;

import dev.cloudflight.FlightData.Point;
import dev.cloudflight.WarehouseArea;
import dev.cloudflight.ui.widget.HubDropdown;
import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import net.minecraft.core.BlockPos;

public final class AreaDepositModalTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        int[] actions={0,0};
        var menu=new HubDropdown(110,10,90,
            new HubDropdown.Choice("普通存货","普通存货",()->actions[0]++),
            new HubDropdown.Choice("选区存货",AreaDepositModal.HELP,()->actions[1]++));
        int left=InputConstants.MOUSE_BUTTON_LEFT;
        check(menu.click(20,10,left)==null && menu.click(50,32,left)==null);
        check(menu.click(50,34,InputConstants.MOUSE_BUTTON_RIGHT)==null);
        check(menu.click(50,20,InputConstants.MOUSE_BUTTON_MIDDLE)==null);
        check(menu.key(InputConstants.KEY_RETURN)==null);
        menu.key(InputConstants.KEY_ESCAPE).run();
        check(actions[0]==0&&actions[1]==0);
        menu.click(50,20,left).run();check(actions[0]==1&&actions[1]==0);
        menu.click(50,42,left).run();check(actions[0]==1&&actions[1]==1);
        check(menu.key(InputConstants.KEY_UP)==null);
        menu.key(InputConstants.KEY_RETURN).run();check(actions[1]==2);
        check(menu.key(InputConstants.KEY_DOWN)==null);
        menu.key(InputConstants.KEY_SPACE).run();check(actions[0]==2);
        var selected = new AreaSelection();
        selected.setName("cargo");
        selected.setExplicitOrigin(BlockPos.ZERO);
        selected.addSubRegionBox(new Box(new BlockPos(4,65,0),new BlockPos(-4,64,0),"A"),false);
        selected.addSubRegionBox(new Box(new BlockPos(8,64,0),new BlockPos(8,64,0),"B"),false);
        String level = "minecraft:overworld";
        WarehouseArea area = AreaDepositModal.read(selected,level);
        check(area.boxes().size() == 2);
        check(area.boxes().stream().anyMatch(b -> b.min().x()==-4 && b.max().y()==65));
        check(!area.inRange(level,new Point(-3.8,64,0)));
        check(!area.inRange(level,new Point(8,64,0)));
        check(area.inRange(level,new Point(7,64,0)));
        check(area.inRange(level,new Point(28,64,0)));
        check(!area.inRange(level,new Point(29,64,0)));
        check(!area.inRange("minecraft:the_nether",new Point(28,64,0)));
        selected.getSubRegionBox("B").setPos2(new BlockPos(9,64,0));
        check(!area.equals(AreaDepositModal.read(selected,level)));
        try { AreaDepositModal.read(null,level); throw new AssertionError(); }
        catch (IllegalArgumentException expected) { check(expected.getMessage().contains("选定")); }
        System.out.println("Passed Litematica selection, immutable corners, disjoint areas, dimension and 20-block boundary");
    }
}
