package dev.cloudflight;

import dev.cloudflight.ui.warehouse.WarehouseQuantity;

public final class WarehouseQuantityTest {
    private static int checks;

    private static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // 64-stackable items: 1 box = 1728, 1 stack = 64
        check(WarehouseQuantity.perBox(64) == 1728, "64-stack box equals 1728");
        check(WarehouseQuantity.total(2, 3, 5, 64) == 2 * 1728 + 3 * 64 + 5, "Combined box+stack+single calculation");
        WarehouseQuantity.Parts p64 = WarehouseQuantity.decompose(3653, 64);
        check(p64.boxes() == 2 && p64.stacks() == 3 && p64.singles() == 5, "Decompose 3653 into 2 boxes, 3 stacks, 5 singles");
        check(p64.total() == 3653, "Roundtrip total matches");

        // 16-stackable items (e.g. ender pearl): 1 box = 432, 1 stack = 16
        check(WarehouseQuantity.perBox(16) == 432, "16-stack box equals 432");
        check(WarehouseQuantity.total(1, 2, 7, 16) == 471, "16-stack combined calculation");
        WarehouseQuantity.Parts p16 = WarehouseQuantity.decompose(471, 16);
        check(p16.boxes() == 1 && p16.stacks() == 2 && p16.singles() == 7, "Decompose 16-stackable item");

        // 1-stackable items (e.g. totem / tool): 1 box = 27
        check(WarehouseQuantity.perBox(1) == 27, "1-stack box equals 27");
        WarehouseQuantity.Parts p1 = WarehouseQuantity.decompose(60, 1);
        check(p1.boxes() == 2 && p1.stacks() == 0 && p1.singles() == 6, "Decompose 1-stackable item skips stacks");

        // Overflow & clamp protection
        check(WarehouseQuantity.total(9_999_999_999L, 0, 0, 64) == WarehouseQuantity.MAX_AMOUNT, "Overflow clamps safely");
        check(WarehouseQuantity.parseNonNegative("  ") == 0L, "Blank input parses as 0");
        check(WarehouseQuantity.parseNonNegative("42") == 42L, "Numeric input parses cleanly");
        boolean rejected = false;
        try {
            WarehouseQuantity.parseNonNegative("-5");
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected, "Negative numbers rejected");
        check(WarehouseQuantity.formatSummary(1728, 64).contains("1盒"), "Summary formats boxes");
        check(WarehouseQuantity.formatSummary(0, 64).equals("0 件"), "Zero summary formats cleanly");

        System.out.println("Passed " + checks + " warehouse box/stack/single quantity checks");
    }
}
