package dev.cloudflight.ui.warehouse;

/**
 * Pure box (shulker = 27 stacks) + stack + single item quantity math.
 * Supports combining arbitrary box counts with stack and single counts, and decomposing totals.
 */
public final class WarehouseQuantity {
    public static final int SLOTS_PER_BOX = 27;
    public static final long MAX_AMOUNT = 1_000_000_000L;

    public record Parts(long boxes, long stacks, long singles, int stackSize) {
        public long perBox() {
            return (long) Math.max(1, stackSize) * SLOTS_PER_BOX;
        }

        public long total() {
            return WarehouseQuantity.total(boxes, stacks, singles, stackSize);
        }

        public String summary() {
            return WarehouseQuantity.formatSummary(total(), stackSize);
        }
    }

    private WarehouseQuantity() {}

    public static int clampStackSize(int maxStackSize) {
        return Math.max(1, Math.min(99, maxStackSize));
    }

    public static long perBox(int maxStackSize) {
        return (long) clampStackSize(maxStackSize) * SLOTS_PER_BOX;
    }

    public static long total(long boxes, long stacks, long singles, int maxStackSize) {
        int s = clampStackSize(maxStackSize);
        long b = Math.max(0L, boxes);
        long st = Math.max(0L, stacks);
        long sg = Math.max(0L, singles);
        long perBox = (long) s * SLOTS_PER_BOX;
        try {
            long sum = Math.addExact(Math.multiplyExact(b, perBox), Math.multiplyExact(st, s));
            sum = Math.addExact(sum, sg);
            return Math.min(MAX_AMOUNT, sum);
        } catch (ArithmeticException overflow) {
            return MAX_AMOUNT;
        }
    }

    public static Parts decompose(long totalAmount, int maxStackSize) {
        int s = clampStackSize(maxStackSize);
        long clamped = Math.max(0L, Math.min(MAX_AMOUNT, totalAmount));
        long perBox = (long) s * SLOTS_PER_BOX;
        long boxes = clamped / perBox;
        long rem = clamped % perBox;
        long stacks = s > 1 ? rem / s : 0;
        long singles = s > 1 ? rem % s : rem;
        return new Parts(boxes, stacks, singles, s);
    }

    public static long parseNonNegative(String text) {
        if (text == null) return 0L;
        String clean = text.strip();
        if (clean.isEmpty()) return 0L;
        if (!clean.matches("[0-9]{1,10}")) throw new IllegalArgumentException("请输入非负整数");
        return Math.min(MAX_AMOUNT, Long.parseLong(clean));
    }

    public static String formatSummary(long totalAmount, int maxStackSize) {
        if (totalAmount <= 0) return "0 件";
        Parts p = decompose(totalAmount, maxStackSize);
        StringBuilder sb = new StringBuilder();
        if (p.boxes() > 0) sb.append(p.boxes()).append("盒");
        if (p.stacks() > 0) {
            if (!sb.isEmpty()) sb.append(" ");
            sb.append(p.stacks()).append("组");
        }
        if (p.singles() > 0) {
            if (!sb.isEmpty()) sb.append(" ");
            sb.append(p.singles()).append("件");
        }
        if (p.boxes() > 0 || p.stacks() > 0) {
            sb.append(" (").append(totalAmount).append(")");
        }
        return sb.toString();
    }
}
