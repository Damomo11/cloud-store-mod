package dev.cloudflight;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RepairControllerTest {
    private static int checks;
    private static void check(boolean value, String message) {checks++;if (!value) throw new AssertionError(message);}
    private static RepairController.Item item(String id, int damage, boolean mending) {return new RepairController.Item(id, id, damage, mending);}
    private static final class Fake implements RepairController.Driver {
        Object player = new Object(), level = new Object(), connection = new Object();
        boolean usable = true, safe = true, ground = true, using, delaySwap;
        double health = 20;int selected, requests, swaps, selections, pendingFrom = -1, pendingTo;
        FlightData.Point position = new FlightData.Point(0, 58, 0);
        final List<RepairController.Item> inventory = new ArrayList<>(Collections.nCopies(36, item("air", 0, false)));
        final List<RepairController.Item> worn = new ArrayList<>();
        String notice = "";
        @Override public RepairController.Frame frame() {return new RepairController.Frame(player, level, connection, "MyPlayer", usable, safe, ground, using, selected, position, health, List.copyOf(inventory), List.copyOf(worn));}
        @Override public void select(int slot) {if (selected != slot) {selections++;selected = slot;}}
        @Override public void swap(int from, int to) {swaps++;if (delaySwap) {pendingFrom = from;pendingTo = to;}else Collections.swap(inventory, from, to);}
        void applySwap() {Collections.swap(inventory, pendingFrom, pendingTo);pendingFrom = -1;}
        @Override public void request() {requests++;}
        @Override public void notice(String message) {notice = message;}
        void damage(int slot, int damage) {var old = inventory.get(slot);inventory.set(slot, item((String)old.key(), damage, old.mending()));}
    }
    private static GeneralData.RepairOptions options(boolean auto) {return new GeneralData.RepairOptions(auto);}
    private static RepairController startBorrow(Fake f) {
        f.inventory.set(0, item("original", 0, false));f.inventory.set(9, item("axe", 40, true));
        var c = new RepairController(f);c.start(options(true), 0);return c;
    }
    public static void main(String[] args) {
        Fake f = new Fake();f.inventory.set(9, item("axe", 10, true));var c = new RepairController(f);c.start(options(false), 0);
        check(!c.running() && f.requests == 0 && f.swaps == 0, "Disabled switching cannot request repair for backpack-only damage");
        f = new Fake();f.inventory.set(0, item("trident", 20, true));f.inventory.set(9, item("axe", 20, true));c = new RepairController(f);c.start(options(false), 0);
        check(c.running() && f.requests == 1 && f.swaps == 0 && f.selections == 0, "Current equipment repair requests once without inventory changes");
        var request = new TeleportRequests.Request("XMCBot01", TeleportRequests.Direction.COME, "tsl tpa accept trusted");
        check(c.expects(request, 100) && c.expects(new TeleportRequests.Request("OtherBot", TeleportRequests.Direction.COME, "x"), 100), "Different responder IDs are eligible during the repair waiting window");
        check(!c.expects(new TeleportRequests.Request("XMCBot01", TeleportRequests.Direction.TRAVEL, "x"), 100), "Repair never authorizes travel-away requests");
        c.accepted("XMCBot01", 100);check(!c.expects(request, 101), "One repair teleport per round");f.damage(0, 0);c.tick(200);
        check(!c.running() && f.inventory.get(9).damage() == 20 && f.swaps == 0, "No-switch mode ends when worn/held targets are repaired and leaves backpack alone");

        f = new Fake();f.selected = 4;f.inventory.set(4, item("original", 0, false));f.inventory.set(1, item("pickaxe", 20, true));
        c = new RepairController(f);c.start(options(true), 0);
        check(f.selected == 1 && f.swaps == 0 && f.requests == 0, "Hotbar target is selected before calling robot");
        c.tick(250);check(f.requests == 1, "Selection is allowed to settle before request");f.damage(1, 0);c.tick(500);
        check(!c.running() && f.selected == 4 && f.swaps == 0, "Hotbar-only repair restores original selection without moving items");

        f = new Fake();c = startBorrow(f);f.inventory.set(10, item("helmet", 30, true));f.inventory.set(20, item("unmendable", 50, false));
        check(f.swaps == 1 && f.requests == 0 && f.inventory.get(0).key().equals("axe"), "Backpack target is swapped into hand, with no early robot request");
        c.tick(400);check(f.requests == 1, "Prepared backpack target triggers one request");c.accepted("XMCBot01", 410);
        f.damage(0, 0);c.tick(500);check(f.swaps == 2 && f.inventory.get(9).damage() == 0, "Repaired borrowed item returns to its original slot");
        c.tick(900);check(f.swaps == 3 && f.inventory.get(0).key().equals("helmet"), "Next damaged item is brought into hand");
        c.tick(1300);f.damage(0, 0);c.tick(1400);c.tick(1800);
        check(!c.running() && f.swaps == 4 && f.requests == 1 && f.selected == 0, "Multiple items repaired in one service round, then stop");
        check(f.inventory.get(0).key().equals("original") && f.inventory.get(9).key().equals("axe") && f.inventory.get(10).key().equals("helmet"), "Original item arrangement fully restored");
        check(f.inventory.get(9).damage() == 0 && f.inventory.get(10).damage() == 0 && f.inventory.get(20).damage() == 50, "Only mendable targets change damage");

        f = new Fake();c = startBorrow(f);c.tick(400);c.stop("manual");
        check(!c.running() && f.swaps == 2 && f.inventory.get(0).key().equals("original") && f.inventory.get(9).key().equals("axe"), "Explicit stop safely reverses an owned swap");
        f = new Fake();c = startBorrow(f);c.tick(400);f.selected = 3;c.tick(500);
        check(!c.running() && f.selected == 3 && f.swaps == 2, "Manual hotbar selection takes priority while borrowed positions are restored");
        f = new Fake();c = startBorrow(f);c.tick(400);f.inventory.set(9, item("manual replacement", 0, false));c.tick(500);
        check(!c.running() && f.swaps == 1 && f.inventory.get(9).key().equals("manual replacement") && f.inventory.get(0).key().equals("axe"), "Unexpected source-slot changes stop without overwriting player items");
        check(f.notice.contains("请检查背包"), "Unsafe restoration is visible to the player");
        f = new Fake();c = startBorrow(f);f.level = new Object();c.tick(400);
        check(!c.running() && f.swaps == 1 && f.requests == 0, "World change prevents all inventory and chat actions");
        f = new Fake();c = startBorrow(f);f.safe = false;c.tick(400);f.safe = true;c.tick(800);
        check(!c.running() && f.swaps == 1 && f.requests == 0, "Opening another container stops permanently without unsafe clicks");
        f = new Fake();c = startBorrow(f);f.health = 0;f.usable = false;c.tick(400);
        check(!c.running() && f.swaps == 1, "Death never triggers restoration inventory clicks");
        f = new Fake();c = startBorrow(f);f.position = new FlightData.Point(4,58,0);c.tick(400);
        check(!c.running() && f.swaps == 2, "Leaving repair distance stops and restores safely");

        f = new Fake();f.delaySwap = true;c = startBorrow(f);c.tick(400);
        check(c.running() && f.requests == 0, "Delayed inventory snapshot does not trigger premature service");
        f.applySwap();f.delaySwap = false;c.tick(800);check(c.running() && f.requests == 1, "Service starts after delayed inventory layout is observed");
        c.stop("manual");
        f = new Fake();f.delaySwap = true;c = startBorrow(f);c.tick(4000);
        check(!c.running() && f.requests == 0 && f.swaps == 1, "Unconfirmed swap times out without retrying or consuming bottles");

        f = new Fake();f.inventory.set(0, item("tool",20,true));c = new RepairController(f);c.start(options(false),0);c.accepted("XMCBot01", 100);f.damage(0,10);c.tick(200);
        c.message("Someone > [XMCBot01 ➥ MyPlayer] 修装备完成：共用了 64 个附魔之瓶。",300);c.tick(2000);
        check(f.requests == 1, "Imitated completion in public chat cannot trigger a new service call");
        c.message("[OtherBot ➥ MyPlayer] 修装备完成：共用了 64 个附魔之瓶。",2100);c.tick(3500);
        check(f.requests == 1, "Other robot's completion is ignored");
        c.message("[XMCBot01 ➥ MyPlayer] 修装备完成：共用了 64 个附魔之瓶。",3600);c.tick(4900);
        check(c.running() && f.requests == 2, "Verified completion plus actual progress permits another required round");
        c.tick(5000);check(f.requests == 2, "No duplicate request while next round is pending");
        check(c.expects(new TeleportRequests.Request("OtherBot", TeleportRequests.Direction.COME, "x"), 5100), "Next round may be served by another robot");
        c.accepted("OtherBot", 5100);c.message("[OtherBot ➥ MyPlayer] 修装备完成：共用了 64 个附魔之瓶。",5200);c.tick(6500);
        check(!c.running() && f.requests == 2, "No-progress round ends instead of consuming bottles indefinitely");
        f = new Fake();c = startBorrow(f);c.tick(400);c.message("[XMCBot01 ➥ MyPlayer] 修装备失败：没有可用的经验瓶。",500);
        check(!c.running() && f.swaps == 2, "Verified bot failure stops and restores inventory");
        f = new Fake();f.inventory.set(0,item("tool",20,true));c = new RepairController(f);c.start(options(false),0);c.tick(75001);
        check(!c.running() && f.requests == 1, "Robot wait timeout never resends blindly");
        f = new Fake();f.inventory.set(0,item("tool",20,true));c = new RepairController(f);c.start(options(false),0);c.accepted("XMCBot01", 100);c.tick(45200);
        check(!c.running() && f.requests == 1, "Missing XP progress stops after bounded wait");
        f = new Fake();f.usable = false;boolean denied = false;
        try {new RepairController(f).start(options(true),0);}catch (IllegalStateException expected) {denied = true;}
        check(denied && f.requests == 0 && f.swaps == 0, "Unavailable/dead client cannot start repair");
        f = new Fake();f.worn.add(item("chestplate",20,true));c = new RepairController(f);c.start(options(false),0);
        check(c.running() && f.requests == 1 && f.swaps == 0, "Worn armor can be repaired without unequipping it");
        f.worn.set(0,item("chestplate",0,true));c.tick(100);check(!c.running(), "Armor-only task completes from observed durability");
        f = new Fake();f.inventory.set(0,item("tool",30,true));c = new RepairController(f);c.start(options(false),0);c.accepted("RepairBot02",100);
        f.damage(0,20);c.tick(200);c.message("[14:02:03] [repairbot02 ➥ MyPlayer] 修装备完成：共用了 64 个附魔之瓶。",300);c.tick(1600);
        check(c.running() && f.requests == 2, "Non-default robot completion is recognized after actual repair progress");
        check(c.expects(new TeleportRequests.Request("NextHelper", TeleportRequests.Direction.COME,"x"),1700), "Responder identity resets for every new round");
        c.accepted("NextHelper",1700);f.damage(0,10);c.tick(1800);
        c.message("[RepairBot02 ➥ MyPlayer] 修装备完成：共用了 64 个附魔之瓶。",1900);c.tick(3200);
        check(f.requests == 2, "Previous round's robot cannot complete the current round");
        c.message("[NextHelper ➥ MyPlayer] 修装备完成：共用了 64 个附魔之瓶。",3300);c.tick(4600);
        check(c.running() && f.requests == 3, "A different second robot may complete the next round");
        c.stop("manual");check(!c.expects(request,4700), "Stopping repair closes the temporary teleport acceptance window");
        System.out.println("Repair controller: " + checks + " checks passed");
    }
}
