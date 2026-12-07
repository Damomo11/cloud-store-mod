package dev.cloudflight;
import dev.cloudflight.building.*;
import dev.cloudflight.mixin.NativePrinterMaterialMixin;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
public final class PrinterMaterialTest extends NativePrinterMaterialMixin {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static CallbackInfoReturnable<Boolean> query(Item item)throws Exception {
        var method=NativePrinterMaterialMixin.class.getDeclaredMethod("flightConsole$carriedMaterialPriority",Item.class,CallbackInfoReturnable.class);method.setAccessible(true);
        var callback=new CallbackInfoReturnable<Boolean>("hasPendingPlacement",true,Boolean.TRUE);method.invoke(new PrinterMaterialTest(),item,callback);return callback;
    }
    public static void main(String[] args)throws Exception {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var items=net.minecraft.core.registries.BuiltInRegistries.ITEM;
        var wool=items.getValue(net.minecraft.resources.Identifier.parse("minecraft:light_gray_wool"));
        var planks=items.getValue(net.minecraft.resources.Identifier.parse("minecraft:cherry_planks"));
        GhastBuilder.running=true;GhastInventory.loose.put(planks,48L);
        var result=query(wool);check(result.isCancelled()&&!result.getReturnValue(),"captured exhausted wool blocked 48 carried planks");
        check(!query(planks).isCancelled(),"available material lost upstream same-item batching");
        GhastInventory.loose.put(wool,6L);check(!query(wool).isCancelled(),"six carried wool were not left to the upstream batching rule");
        GhastInventory.loose.remove(wool);GhastBuilder.running=false;int reads=GhastInventory.reads;
        check(!query(wool).isCancelled()&&reads==GhastInventory.reads,"manual printer preference changed outside construction");
        System.out.println("Passed real material hook: depleted wool, retained mixed stock, upstream batching and inactive pass-through");
    }
}
