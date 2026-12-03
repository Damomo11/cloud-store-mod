package dev.cloudflight;

import dev.cloudflight.building.GhastInventory;

public final class GhastBoxDeltaTest {
    private static void expect(boolean value,boolean expected,String reason) {
        if(value!=expected)throw new AssertionError(reason);
    }
    public static void main(String[] args) {
        expect(GhastInventory.transferBalanced(false,52,308,1216,960,256),true,"captured52 plus real256 transfer must balance");
        expect(GhastInventory.transferBalanced(false,0,308,1216,960,256),false,"stale zero baseline must still fail conservation");
        expect(GhastInventory.transferBalanced(false,0,256,1216,960,256),true,"ordinary extraction");
        expect(GhastInventory.transferBalanced(false,52,308,1216,959,256),false,"one missing item cannot be accepted");
        expect(GhastInventory.transferBalanced(false,320,320,1216,1216,256),true,"already enough with untouched box");
        expect(GhastInventory.transferBalanced(false,0,0,1216,1216,256),false,"empty no-progress extraction");
        expect(GhastInventory.transferBalanced(true,128,64,0,64,0),true,"real packing");
        expect(GhastInventory.transferBalanced(true,128,128,0,0,0),false,"packing must actually move items");
        expect(GhastInventory.transferBalanced(false,52,51,1216,1217,256),false,"reverse transfer cannot be accepted as extraction");
        System.out.println("Passed captured late-inventory delta, exact conservation, safe no-op, packing and mismatch checks");
    }
}
