package dev.cloudflight.compat;

import java.util.*;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.*;

/** Optional integration mixins must never bind against another printer with the same mod ID. */
public final class OptionalMixinPlugin implements IMixinConfigPlugin {
    public void onLoad(String mixinPackage) {}
    public String getRefMapperConfig(){return null;}
    public boolean shouldApplyMixin(String targetClassName,String mixinClassName){
        if(mixinClassName.endsWith("TweakerooFreecamInputMixin"))return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("tweakeroo");
        if(mixinClassName.endsWith("FreecamMinecraftPickMixin"))return dev.cloudflight.BuildTarget.MINECRAFT.startsWith("26.");
        if(mixinClassName.endsWith("FreecamRendererPickMixin"))return !dev.cloudflight.BuildTarget.MINECRAFT.startsWith("26.");
        if(mixinClassName.contains("NativePrinter")||mixinClassName.endsWith("LegacyProjectionSaveMixin")||mixinClassName.endsWith("GhastMiningGuardMixin")||mixinClassName.endsWith("GhastProjectionWorldMixin"))return PrinterCapabilities.supported();
        return true;
    }
    public void acceptTargets(Set<String> mine,Set<String> others){}
    public List<String> getMixins(){return null;}
    public void preApply(String name,ClassNode node,String mixin,IMixinInfo info){}
    public void postApply(String name,ClassNode node,String mixin,IMixinInfo info){}
}
