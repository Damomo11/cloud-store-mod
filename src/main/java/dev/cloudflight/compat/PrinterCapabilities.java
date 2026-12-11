package dev.cloudflight.compat;

import dev.cloudflight.BuildTarget;
import java.io.InputStream;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

/** Probe optional printer signatures without loading its classes on unsupported clients. */
public final class PrinterCapabilities {
    private PrinterCapabilities() {}
    private static boolean method(String name,String method,String descriptor) {
        try(InputStream input=PrinterCapabilities.class.getClassLoader().getResourceAsStream(name.replace('.','/')+".class")) {
            if(input==null)return false;
            ClassNode node=new ClassNode();new ClassReader(input).accept(node,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            return node.methods.stream().anyMatch(m->m.name.equals(method)&&m.desc.equals(descriptor));
        }catch(java.io.IOException error){return false;}
    }
    public static boolean supported() {
        var fabric=FabricLoader.getInstance();
        if(BuildTarget.MINECRAFT.equals("26.2"))return false;
        if(!fabric.isModLoaded("litematica")||!fabric.isModLoaded("litematica-printer"))return false;
        if(BuildTarget.MINECRAFT.startsWith("1."))return false;
        if(BuildTarget.MINECRAFT.equals("26.3"))return method("me.aleksilassila.litematica.printer.compat26_3.PrinterAccess","configure","(I)V")
            && method("me.aleksilassila.litematica.printer.compat26_3.PrinterGate","allows","()Z");
        return method("me.aleksilassila.litematica.printer.utils.ConfigUtils","isPrinterEnable","()Z")
            && method("me.aleksilassila.litematica.printer.printer.ActionManager","clearQueue","()V")
            && fabric.getModContainer("litematica-printer").orElseThrow().getMetadata().getVersion().getFriendlyString().startsWith("1.4-EMT+");
    }
    public static boolean buildingSupported(){
        var fabric=FabricLoader.getInstance();
        return BuildTarget.MINECRAFT.equals("26.2")?fabric.isModLoaded("litematica") && !fabric.isModLoaded("litematica-printer"):supported();
    }
    public static String unavailableReason(){
        var fabric=FabricLoader.getInstance();
        if(!fabric.isModLoaded("litematica"))return "缺少 Litematica 投影模组，请安装与当前游戏匹配的版本。";
        if(!fabric.isModLoaded("litematica-printer"))return "缺少 EMT 投影打印器，请安装与当前游戏匹配的版本。";
        if(BuildTarget.MINECRAFT.startsWith("1."))return "当前游戏版本支持云仓，乐魂自动建造需要 26.x。";
        return "当前 EMT 打印器接口不兼容，请使用与当前游戏匹配的适配版本。";
    }
}
