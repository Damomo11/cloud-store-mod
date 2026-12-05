package dev.cloudflight.ui.assistant;

import dev.cloudflight.FlightClient;
import dev.cloudflight.GeneralData;
import dev.cloudflight.TeleportRequests;
import dev.cloudflight.ui.shell.HubShellScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Registers all built-in Daily Assistant features, including Auto Flight (marked 测试中). */
public final class BuiltinAssistantFeatures {
    private BuiltinAssistantFeatures() {}

    public static AssistantRegistry createDefault() {
        AssistantRegistry registry = new AssistantRegistry();
        registry.register(new AutoReconnectFeature());
        registry.register(new FreecamFeature());

        registry.register(new TeleportFeature(
            "tpa-come",
            "同意传送到我",
            "自动同意允许名单内的玩家 TPA 到你的位置",
            TeleportRequests.Direction.COME,
            Items.ENDER_PEARL
        ));

        registry.register(new TeleportFeature(
            "tpa-travel",
            "同意请求我过去",
            "自动同意 TPAHere；接受前自动停止飞行与修装备",
            TeleportRequests.Direction.TRAVEL,
            Items.CHORUS_FRUIT
        ));

        registry.register(new AssistantFeature() {
            @Override public String id() { return "repair-self"; }
            @Override public String title() { return "修自己装备"; }
            @Override public String description() { return "调用 !修装备 机器人，站在原地等待经验瓶"; }
            @Override public ItemStack icon() { return new ItemStack(Items.EXPERIENCE_BOTTLE); }
            @Override public boolean isRunning(FlightClient app) { return app.repairing(); }
            @Override public String actionLabel(FlightClient app) { return app.repairing() ? "停止" : "开始"; }
            @Override public KeyMapping keyMapping(FlightClient app) { return app.repairKey(); }
            @Override public String settingsLabel() { return "选项"; }

            @Override
            public String statusSummary(FlightClient app) {
                if (app.repairing()) return app.repairStatus();
                boolean sw = app.general().settings(app.serverScope()).repair().autoSwitch();
                return sw ? "自动换背包待修：开" : "仅修手持与穿戴";
            }

            @Override
            public void onPrimaryAction(HubShellScreen shell) {
                try {
                    shell.app().toggleRepair();
                    shell.rebuildPreservingFocus();
                } catch (Exception e) {
                    shell.showMessage(FlightClient.message(e), true);
                }
            }

            @Override
            public void onOpenSettings(HubShellScreen shell) {
                shell.openModal(new RepairSettingsModal(shell.app()));
            }
        });

        registry.register(new AssistantFeature() {
            @Override public String id() { return "repair-other"; }
            @Override public String title() { return "帮他人修装备"; }
            @Override public String description() { return "消耗当前默认云仓经验瓶，为指定玩家修装备"; }
            @Override public ItemStack icon() { return new ItemStack(Items.ANVIL); }
            @Override public String actionLabel(FlightClient app) { return "指定玩家"; }

            @Override
            public String statusSummary(FlightClient app) {
                return app.warehouse().loggedIn() ? ("默认仓：" + app.warehouse().ownerLabel()) : "需先登录云端仓库";
            }

            @Override
            public void onPrimaryAction(HubShellScreen shell) {
                shell.openModal(new OtherRepairModal(shell.app()));
            }
        });

        registry.register(new AssistantFeature() {
            @Override public String id() { return "auto-flight"; }
            @Override public String title() { return "自动飞行"; }
            @Override public String description() { return "激流三叉戟 + 鞘翅远程自动导航、避障与落点识别"; }
            @Override public ItemStack icon() { return new ItemStack(Items.ELYTRA); }
            @Override public String cornerBadge(FlightClient app) { return "测试中"; }
            @Override public boolean isRunning(FlightClient app) { return app.flying(); }
            @Override public String actionLabel(FlightClient app) { return app.flying() ? "查看遥测" : "打开"; }

            @Override
            public String statusSummary(FlightClient app) {
                if (app.flying()) return FlightClient.phaseLabel(app.controller().phase()) + " · " + Math.round(app.controller().speed()) + " 格/秒";
                return "耐久下限 " + app.options().durabilityPercent() + "% · " + app.dimensionLabel();
            }

            @Override
            public void onPrimaryAction(HubShellScreen shell) {
                shell.state().assistantFlightOpen = true;
                shell.rebuildPreservingFocus();
            }
        });

        registry.register(new AssistantFeature() {
            @Override public String id() { return "quick-deposit"; }
            @Override public String title() { return "一键叫机器人存货"; }
            @Override public String description() { return "向当前云端仓库发起存货请求并自动接应 TPA"; }
            @Override public ItemStack icon() { return new ItemStack(Items.SHULKER_BOX); }
            @Override public String actionLabel(FlightClient app) { return "存货"; }

            @Override
            public String statusSummary(FlightClient app) {
                if (!app.warehouse().loggedIn()) return "需先登录云端仓库";
                return app.warehouse().busy() ? "云仓请求处理中…" : ("目标：" + app.warehouse().ownerLabel());
            }

            @Override
            public void onPrimaryAction(HubShellScreen shell) {
                try {
                    shell.app().warehouse().deposit();
                    shell.showMessage("已向机器人提交存货请求", false);
                } catch (Exception e) {
                    shell.showMessage(FlightClient.message(e), true);
                }
            }
        });

        return registry;
    }

    private static final class TeleportFeature implements AssistantFeature {
        private final String id, title, desc;
        private final TeleportRequests.Direction direction;
        private final net.minecraft.world.item.Item iconItem;

        TeleportFeature(String id, String title, String desc, TeleportRequests.Direction direction, net.minecraft.world.item.Item iconItem) {
            this.id = id;
            this.title = title;
            this.desc = desc;
            this.direction = direction;
            this.iconItem = iconItem;
        }

        @Override public String id() { return id; }
        @Override public String title() { return title; }
        @Override public String description() { return desc; }
        @Override public ItemStack icon() { return new ItemStack(iconItem); }
        @Override public boolean hasToggle() { return true; }
        @Override public String settingsLabel() { return "名单"; }

        @Override
        public KeyMapping keyMapping(FlightClient app) {
            return direction == TeleportRequests.Direction.COME ? app.comeKey() : app.travelKey();
        }

        @Override
        public boolean isToggledOn(FlightClient app) {
            return app.general().settings(app.serverScope()).rule(direction).enabled();
        }

        @Override
        public String statusSummary(FlightClient app) {
            GeneralData.Rule rule = app.general().settings(app.serverScope()).rule(direction);
            return (rule.mode() == GeneralData.Mode.WHITELIST ? "白名单 " + rule.whitelist().size() : "黑名单 " + rule.blacklist().size()) + " 人";
        }

        @Override
        public void onPrimaryAction(HubShellScreen shell) {
            try {
                shell.app().toggleTeleport(direction);
                shell.rebuildPreservingFocus();
            } catch (Exception e) {
                shell.showMessage(FlightClient.message(e), true);
            }
        }

        @Override
        public void onOpenSettings(HubShellScreen shell) {
            shell.openModal(new TeleportListModal(shell.app(), direction));
        }
    }
}
