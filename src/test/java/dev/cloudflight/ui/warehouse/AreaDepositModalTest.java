package dev.cloudflight.ui.warehouse;

import dev.cloudflight.FlightData.Point;
import dev.cloudflight.WarehouseArea;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import net.minecraft.core.BlockPos;

public final class AreaDepositModalTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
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
