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
    private static void field(Object owner,String name,Object value)throws Exception {
        var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);f.set(owner,value);
    }
    private static me.aleksilassila.litematica.printer.printer.SchematicBlockContext context(net.minecraft.world.level.block.state.BlockState actual)throws Exception {
        var f=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");f.setAccessible(true);var unsafe=(sun.misc.Unsafe)f.get(null);
        var ctx=(me.aleksilassila.litematica.printer.printer.SchematicBlockContext)unsafe.allocateInstance(me.aleksilassila.litematica.printer.printer.SchematicBlockContext.class);
        field(ctx,"blockPos",new net.minecraft.core.BlockPos(4,170,8));field(ctx,"currentState",actual);field(ctx,"requiredState",net.minecraft.world.level.block.Blocks.POTTED_CACTUS.defaultBlockState());return ctx;
    }
    private static void observePotStep(net.minecraft.world.level.block.state.BlockState actual,String step,me.aleksilassila.litematica.printer.enums.BlockMatchResult match,Item expected)throws Exception {
        var ctx=context(actual);var guide=new me.aleksilassila.litematica.printer.guide.guides.FlowerPotGuide(ctx);
        var decision=guide.getClass().getDeclaredMethod(step,me.aleksilassila.litematica.printer.enums.BlockMatchResult.class);decision.setAccessible(true);
        var action=((me.aleksilassila.litematica.printer.guide.Result)decision.invoke(guide,match)).action();
        var harness=new PrinterMaterialTest();
        for(var entry:java.util.Map.of("action",(Object)action,"ctx",(Object)ctx).entrySet()){var f=NativePrinterMaterialMixin.class.getDeclaredField(entry.getKey());f.setAccessible(true);f.set(harness,entry.getValue());}
        var method=NativePrinterMaterialMixin.class.getDeclaredMethod("flightConsole$workMaterials",net.minecraft.core.BlockPos.class,java.util.concurrent.atomic.AtomicReference.class,org.spongepowered.asm.mixin.injection.callback.CallbackInfo.class);method.setAccessible(true);
        for(boolean waiting:new boolean[]{true,false}){
            GhastBuilder.waiting=waiting;
            var ci=new org.spongepowered.asm.mixin.injection.callback.CallbackInfo("executeIteration",true);
            method.invoke(harness,ctx.blockPos,new java.util.concurrent.atomic.AtomicReference<Boolean>(false),ci);
            check(ci.isCancelled()==waiting,"material change guard did not gate the native action before inventory switching");
        }
        check(GhastBuilder.requirement.items().equals(java.util.List.of(expected)),"upstream "+step+" material did not reach the coordinator");
        check(GhastBuilder.requirement.current(actual),"observed work lost its actual-state binding");
    }
    public static void main(String[] args)throws Exception {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        net.minecraft.core.HolderLookup.Provider lookup;
        if(BuildTarget.MINECRAFT.equals("26.1.2"))lookup=(net.minecraft.core.HolderLookup.Provider)net.minecraft.data.registries.VanillaRegistries.class.getMethod("createLookup").invoke(null);
        else {
            var world=net.minecraft.data.registries.VanillaRegistries.class.getMethod("createWorldLookup").invoke(null);
            lookup=(net.minecraft.core.HolderLookup.Provider)net.minecraft.data.registries.VanillaRegistries.class.getMethod("createReloadableLookup",net.minecraft.core.HolderLookup.Provider.class).invoke(null,world);
        }
        net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(pending->pending.apply());
        var items=net.minecraft.core.registries.BuiltInRegistries.ITEM;
        var wool=items.getValue(net.minecraft.resources.Identifier.parse("minecraft:light_gray_wool"));
        var planks=items.getValue(net.minecraft.resources.Identifier.parse("minecraft:cherry_planks"));
        GhastBuilder.running=true;GhastInventory.loose.put(planks,48L);
        var result=query(wool);check(result.isCancelled()&&!result.getReturnValue(),"captured exhausted wool blocked 48 carried planks");
        check(!query(planks).isCancelled(),"available material lost upstream same-item batching");
        GhastInventory.loose.put(wool,6L);check(!query(wool).isCancelled(),"six carried wool were not left to the upstream batching rule");
        GhastInventory.loose.remove(wool);GhastBuilder.running=false;int reads=GhastInventory.reads;
        check(!query(wool).isCancelled()&&reads==GhastInventory.reads,"manual printer preference changed outside construction");
        GhastBuilder.running=true;
        observePotStep(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),"onBuildActionMissingBlock",me.aleksilassila.litematica.printer.enums.BlockMatchResult.MISSING,net.minecraft.world.item.Items.FLOWER_POT);
        check(!GhastBuilder.requirement.ready(java.util.Map.of(planks,48L),i->false),"unrelated planks made an empty pot step ready");
        check(GhastBuilder.requirement.ready(java.util.Map.of(net.minecraft.world.item.Items.FLOWER_POT,1L),i->false),"carried pot did not satisfy the first step");
        check(!GhastBuilder.requirement.current(net.minecraft.world.level.block.Blocks.FLOWER_POT.defaultBlockState()),"a placed pot retained the stale first-step requirement");
        observePotStep(net.minecraft.world.level.block.Blocks.FLOWER_POT.defaultBlockState(),"onBuildActionWrongBlock",me.aleksilassila.litematica.printer.enums.BlockMatchResult.WRONG_BLOCK,net.minecraft.world.item.Items.CACTUS);
        check(!GhastBuilder.requirement.ready(java.util.Map.of(net.minecraft.world.item.Items.FLOWER_POT,6L),i->false),"spare pots substituted for the missing cactus");
        check(GhastBuilder.requirement.ready(java.util.Map.of(net.minecraft.world.item.Items.CACTUS,1L),i->false),"cactus did not complete the upstream second step");
        var remaining=GhastWorkMaterials.remaining(java.util.List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FLOWER_POT),new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CACTUS)),java.util.List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FLOWER_POT)));
        check(remaining.equals(java.util.Map.of(net.minecraft.world.item.Items.CACTUS,1L)),"installed pot was bought again");
        check(GhastWorkMaterials.remaining(java.util.List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE_SLAB,2)),java.util.List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE_SLAB))).equals(java.util.Map.of(net.minecraft.world.item.Items.STONE_SLAB,1L)),"half slab was not deducted");
        var tools=GhastWorkMaterials.observe(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),new Item[]{net.minecraft.world.item.Items.FLINT_AND_STEEL,net.minecraft.world.item.Items.FIRE_CHARGE});
        check(tools.ready(java.util.Map.of(),i->i==net.minecraft.world.item.Items.FLINT_AND_STEEL),"existing tool was rejected because it was not a plain building stack");
        check(GhastWorkMaterials.observe(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),new Item[]{net.minecraft.world.item.Items.AIR}).ready(java.util.Map.of(),i->false),"free-hand click requested material");
        System.out.println("Passed real material hook: depleted wool, batching, real upstream pot/cactus actions, state invalidation, installed components and tools");
    }
}
