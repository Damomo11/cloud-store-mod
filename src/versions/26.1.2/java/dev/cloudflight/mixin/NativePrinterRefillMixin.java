package dev.cloudflight.mixin;
import dev.cloudflight.building.GhastBuilder;import net.minecraft.client.player.LocalPlayer;import net.minecraft.world.item.Item;import java.util.Collection;
import org.spongepowered.asm.mixin.*;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
/** The coordinator owns cloud orders; the ordinary printer remains unchanged outside its task. */
@Pseudo @Mixin(targets="me.aleksilassila.litematica.printer.utils.CloudStoreUtils",remap=false)
public abstract class NativePrinterRefillMixin {
 @Inject(method="tryRequestRefillMany",at=@At("HEAD"),cancellable=true)
 private static void flightConsole$many(LocalPlayer player,Collection<Item> items,int amount,CallbackInfoReturnable<Boolean> result){if(GhastBuilder.active())result.setReturnValue(false);}
 @Inject(method="tryRequestRefillImmediate",at=@At("HEAD"),cancellable=true)
 private static void flightConsole$one(LocalPlayer player,Item item,int amount,CallbackInfoReturnable<Boolean> result){if(GhastBuilder.active())result.setReturnValue(false);}
}
