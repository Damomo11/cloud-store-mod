package dev.cloudflight;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Repair coordination, isolated from native inventory access so delayed updates can be tested. */
public final class RepairController {
    public record Item(Object key, String name, int damage, boolean mending) {
        public boolean damaged() {return mending && damage > 0;}
    }
    public record Frame(Object player, Object level, Object connection, String self, boolean usable, boolean safeMenu,
                        boolean ground, boolean usingItem, int selected, FlightData.Point position, double health,
                        List<Item> inventory, List<Item> worn) {}
    public interface Driver {
        Frame frame();
        void select(int hotbar);
        void swap(int inventorySlot, int hotbar);
        void request();
        void notice(String message);
    }
    private enum Stage { REPAIR, SWAP_IN, SWAP_BACK }
    private final Driver driver;
    private Frame origin;
    private GeneralData.RepairOptions options;
    private boolean active, requested, accepted, roundDone;
    private int expectedSelected, borrowedFrom = -1, lastDamage, roundDamage;
    private Item originalWork, borrowedItem;
    private Stage stage = Stage.REPAIR;
    private long began, lastProgress, requestedAt, roundDoneAt, settledAt, swapDeadline;
    private String status = "", finishAfterRestore, responder;
    private Pattern botMessage;
    public RepairController(Driver driver) {this.driver = Objects.requireNonNull(driver);}
    public boolean running() {return active;}
    public String status() {return status;}

    public void start(GeneralData.RepairOptions options, long now) {
        if (active) throw new IllegalStateException("已有修复任务");
        Frame frame = driver.frame();
        if (!frame.usable() || !frame.safeMenu() || !frame.ground() || frame.usingItem() || frame.health() <= 0)
            throw new IllegalStateException("请先重生并站在安全地面，关闭其他容器和物品使用");
        this.options = Objects.requireNonNull(options);origin = frame;expectedSelected = frame.selected();
        borrowedFrom = -1;stage = Stage.REPAIR;finishAfterRestore = null;
        requested = accepted = roundDone = false;responder = null;began = lastProgress = now;settledAt = now;
        lastDamage = damage(frame);
        if (lastDamage == 0) {status = "没有需要经验修补的物品";driver.notice(status);return;}
        botMessage = Pattern.compile("^(?:\\[\\d{2}:\\d{2}:\\d{2}\\]\\s*)?\\[([A-Za-z0-9_]{3,16})\\s*➥\\s*" + Pattern.quote(frame.self()) + "\\]\\s+(.+)$", Pattern.CASE_INSENSITIVE);
        active = true;status = "准备修装备";tick(now);
    }
    public void tick(long now) {
        if (!active) return;
        try {step(now);} catch (RuntimeException failure) {
            active = false;status = "修复已停止：" + FlightClient.message(failure) + (borrowedFrom >= 0 ? "；请检查临时拿出的物品" : "");driver.notice(status);
        }
    }
    private void step(long now) {
        Frame f = driver.frame();
        if (!sameContext(f)) {stop("连接或维度已变化", false);return;}
        if (!f.usable() || !f.safeMenu() || !f.ground() || f.usingItem() || f.health() < origin.health() - .01
                || f.position().distance(origin.position()) > 3.5 || Math.abs(f.position().y() - origin.position().y()) > 3.5) {
            stop("位置、装备操作或界面已变化", true);return;
        }
        if (f.selected() != expectedSelected) {stop("检测到手动切换快捷栏", true);return;}
        if (now - began > 300_000) {stop("修复任务超时", true);return;}
        if (stage != Stage.REPAIR) {
            boolean arrived = stage == Stage.SWAP_IN ? borrowedLayout(f) : originalLayout(f);
            boolean previous = stage == Stage.SWAP_IN ? originalLayout(f) : borrowedLayout(f);
            if (!arrived && !previous) {stop("交换期间背包发生变化", false);return;}
            if (!arrived || now < settledAt) {
                if (now > swapDeadline) stop("背包交换未能确认", true);
                return;
            }
            if (stage == Stage.SWAP_BACK) {
                borrowedFrom = -1;
                if (finishAfterRestore != null) {complete(finishAfterRestore, f);return;}
            }
            stage = Stage.REPAIR;
        }
        if (now < settledAt) return;
        if (borrowedFrom >= 0 && !borrowedLayout(f)) {stop("手持物品或原栏位已变化", true);return;}
        int remaining = damage(f);
        if (remaining < lastDamage) lastProgress = now;
        lastDamage = remaining;
        if (remaining == 0) {finish("可修补物品已全部修复", f, now);return;}
        if (options.autoSwitch() && !f.inventory().get(expectedSelected).damaged()) {
            if (borrowedFrom >= 0) {restore(f, now);return;}
            int next = -1;
            for (int i = 0; i < f.inventory().size(); i++) if (f.inventory().get(i).damaged()) {next = i;break;}
            if (next >= 0) {
                if (next < 9) {expectedSelected = next;driver.select(next);settledAt = now + 250;return;}
                originalWork = f.inventory().get(origin.selected());borrowedItem = f.inventory().get(next);borrowedFrom = next;
                expectedSelected = origin.selected();driver.select(expectedSelected);driver.swap(next, expectedSelected);
                stage = Stage.SWAP_IN;settledAt = now + 400;swapDeadline = now + 3000;return;
            }
        }
        if (!requested) request(f, now);
        else if (roundDone && now - roundDoneAt >= 1250) {
            if (remaining >= roundDamage) {finish("本轮没有观察到耐久恢复，请检查经验修补和机器人", f, now);return;}
            request(f, now);
        } else if (now - requestedAt > 75_000 && !accepted) {finish("等待修装备机器人超时", f, now);return;}
        else if (accepted && now - lastProgress > 45_000) {finish("长时间没有经验修补进度，已停止", f, now);return;}
        status = (accepted ? "修复中：" : "等待机器人：") + (f.inventory().get(expectedSelected).damaged() ? f.inventory().get(expectedSelected).name() : "穿戴 / 副手装备") + " · 剩余耐久损伤 " + remaining;
    }
    private void request(Frame f, long now) {
        driver.request();requested = true;accepted = roundDone = false;responder = null;requestedAt = lastProgress = now;roundDamage = damage(f);status = "已调用机器人，请站在原地等待";driver.notice(status);
    }
    public boolean expects(TeleportRequests.Request request, long now) {
        return active && requested && !accepted && request != null && request.direction() == TeleportRequests.Direction.COME
            && now - requestedAt <= 75_000;
    }
    public void accepted(String player, long now) {if (active) {responder = GeneralData.playerId(player);accepted = true;lastProgress = now;status = "机器人已获准传送，请站在原地等待";}}
    public void message(String text, long now) {
        if (!active || !requested) return;
        var match = botMessage.matcher(text);
        if (!match.matches()) return;
        String sender = match.group(1), body = match.group(2);
        if (responder != null && !responder.equalsIgnoreCase(sender)) return;
        if (body.contains("失败") || body.contains("已取消") || body.contains("没有可用")) {stop("机器人：" + body, true);return;}
        if ((accepted || lastDamage < roundDamage) && (body.contains("修装备完成") || body.contains("修装备已完成"))) {responder = sender;roundDone = true;roundDoneAt = now;}
    }
    public void stop(String reason) {stop(reason, true);}
    private void stop(String reason, boolean restore) {
        if (!active) return;
        Frame f = driver.frame();String message = reason;
        try {
            if (borrowedFrom >= 0) {
                if (restore && sameContext(f) && f.safeMenu() && f.health() > 0 && !f.usingItem() && borrowedLayout(f)) driver.swap(borrowedFrom, origin.selected());
                else if (!sameContext(f) || !originalLayout(f)) message += "；临时物品未自动换回，请检查背包";
            }
            if (sameContext(f) && f.safeMenu() && !f.usingItem() && f.selected() == expectedSelected && f.health() > 0) driver.select(origin.selected());
        } finally {active = false;borrowedFrom = -1;status = message;driver.notice(status);}
    }
    private void finish(String message, Frame f, long now) {
        if (borrowedFrom >= 0) {finishAfterRestore = message;restore(f, now);}else complete(message, f);
    }
    private void complete(String message, Frame f) {
        if (sameContext(f) && f.selected() == expectedSelected) driver.select(origin.selected());active = false;status = message;driver.notice(message);
    }
    private void restore(Frame f, long now) {
        if (!borrowedLayout(f)) {stop("恢复前背包已变化", false);return;}
        driver.swap(borrowedFrom, origin.selected());stage = Stage.SWAP_BACK;settledAt = now + 400;swapDeadline = now + 3000;
    }
    private boolean sameContext(Frame f) {return f.player() == origin.player() && f.level() == origin.level() && f.connection() == origin.connection();}
    private static boolean stable(Item actual, Item expected) {return Objects.equals(actual.key(), expected.key()) && actual.damage() == expected.damage();}
    private static boolean repaired(Item actual, Item expected) {return Objects.equals(actual.key(), expected.key()) && actual.damage() >= 0 && actual.damage() <= expected.damage();}
    private boolean borrowedLayout(Frame f) {return borrowedFrom >= 0 && f.inventory().size() > borrowedFrom && stable(f.inventory().get(borrowedFrom), originalWork) && repaired(f.inventory().get(origin.selected()), borrowedItem);}
    private boolean originalLayout(Frame f) {return borrowedFrom >= 0 && f.inventory().size() > borrowedFrom && stable(f.inventory().get(origin.selected()), originalWork) && repaired(f.inventory().get(borrowedFrom), borrowedItem);}
    private int damage(Frame f) {
        int total = 0;
        if (options.autoSwitch()) {for (Item item : f.inventory()) if (item.damaged()) total += item.damage();}
        else if (f.selected() >= 0 && f.selected() < f.inventory().size() && f.inventory().get(f.selected()).damaged()) total += f.inventory().get(f.selected()).damage();
        for (Item item : f.worn()) if (item.damaged()) total += item.damage();return total;
    }
}
