package dev.cloudflight.compat;

import net.minecraft.client.Minecraft;

/** Observe a foreign camera without registering hotkeys, changing it or modifying another mod. */
public final class AutomationCameraGuard {
    private AutomationCameraGuard(){}
    public static boolean detached(){var mc=Minecraft.getInstance();return mc.player!=null&&mc.level!=null&&mc.getCameraEntity()!=mc.player;}
    public static void requireBody(){if(detached())throw new IllegalStateException("请先退出其他模组的相机视角，再使用自动任务");}
}
