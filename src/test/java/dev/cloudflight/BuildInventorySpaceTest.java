package dev.cloudflight;

import dev.cloudflight.building.GhastInventory;
import dev.cloudflight.building.GhastMaterialWindow;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemContainerContents;

public final class BuildInventorySpaceTest {
    private static void expect(ItemStack stack,Set<Item> materials,boolean first,boolean allowed,String message){if(GhastInventory.constructionSlot(stack,materials,first)!=allowed)throw new AssertionError(message);}
    private static ItemStack box(List<ItemStack> contents){var stack=new ItemStack(Items.SHULKER_BOX);stack.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(contents));return stack;}
    public static void main(String[] args)throws Exception {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();var materials=Set.of(Items.STONE,Items.SPRUCE_PLANKS);
        // The headless 26.3 registry has no loaded item-component datapack. Bind only the vanilla
        // stack limits used by this fixture; older runtimes bind their defaults during bootstrap.
        for(var item:List.of(Items.STONE,Items.SPRUCE_PLANKS,Items.APPLE,Items.SHULKER_BOX)){
            var holder=item.builtInRegistryHolder();try{
                var bound=holder.getClass().getMethod("areComponentsBound");
                if(!(boolean)bound.invoke(holder))holder.getClass().getMethod("bindComponents",net.minecraft.core.component.DataComponentMap.class).invoke(holder,net.minecraft.core.component.DataComponentMap.builder().set(DataComponents.MAX_STACK_SIZE,item==Items.SHULKER_BOX?1:64).build());
            }catch(NoSuchMethodException olderRuntime){}
        }
        expect(ItemStack.EMPTY,materials,true,true,"first start must accept empty slots");
        expect(new ItemStack(Items.STONE,64),materials,true,false,"first start cannot count carried construction material as empty");
        expect(new ItemStack(Items.STONE,64),materials,false,true,"resume should reuse carried material slots");
        expect(new ItemStack(Items.APPLE,64),materials,false,false,"non-project item cannot count as construction capacity");
        var custom=new ItemStack(Items.STONE);custom.set(DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("protected"));expect(custom,materials,false,false,"named material cannot count as plain construction stock");
        var full=box(Collections.nCopies(27,new ItemStack(Items.STONE,64)));expect(full,materials,true,false,"full material box is not empty on first start");expect(full,materials,false,true,"one box of project materials must count as a reusable slot");
        expect(box(List.of(new ItemStack(Items.STONE),new ItemStack(Items.APPLE))),materials,false,false,"mixed box containing foreign items is protected");
        expect(box(List.of(custom)),materials,false,false,"box of custom material is protected");
        expect(box(List.of()),materials,false,true,"empty box can be reused after initial start");
        var storage=GhastInventory.class.getDeclaredMethod("storageBox",ItemStack.class,Set.class);storage.setAccessible(true);
        if(!(boolean)storage.invoke(null,box(List.of(new ItemStack(Items.STONE))),materials))throw new AssertionError("safe project box not usable for storage");
        if((boolean)storage.invoke(null,box(List.of(new ItemStack(Items.APPLE))),materials))throw new AssertionError("foreign box used for packing");
        var named=box(List.of());named.set(DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("纪念盒"));
        if((boolean)storage.invoke(null,named,materials))throw new AssertionError("named box used for automatic packing");
        if((boolean)storage.invoke(null,box(List.of()),Set.of(Items.SHULKER_BOX)))throw new AssertionError("construction box consumed as storage");
        var tagged=box(List.of());
        var data=new net.minecraft.nbt.CompoundTag();
        data.putString("AxShulkers-UUID","12345678-1234-1234-1234-123456789abc");
        tagged.set(DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(data));
        if(!(boolean)storage.invoke(null,tagged,materials))throw new AssertionError("TSL portable empty box not usable");
        var sameBox=GhastInventory.class.getDeclaredMethod("sameSourceBox",ItemStack.class,ItemStack.class);sameBox.setAccessible(true);
        var packed=tagged.copy();packed.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.STONE,64))));
        if(!(boolean)sameBox.invoke(null,tagged,packed) || !(boolean)sameBox.invoke(null,box(List.of()),packed))
            throw new AssertionError("updated contents or a first server-assigned box identity rejected");
        var other=packed.copy();var otherTag=data.copy();otherTag.putString("AxShulkers-UUID","87654321-1234-1234-1234-123456789abc");
        other.set(DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(otherTag));
        if((boolean)sameBox.invoke(null,tagged,other) || (boolean)sameBox.invoke(null,tagged,box(List.of())))
            throw new AssertionError("a different or missing portable box identity was accepted");
        var sourceSlot=GhastInventory.class.getDeclaredMethod("sourceBoxSlot",ItemStack.class,int.class,List.class);sourceSlot.setAccessible(true);
        var slots=new ArrayList<ItemStack>(Collections.nCopies(36,ItemStack.EMPTY));
        slots.set(9,packed);
        if((int)sourceSlot.invoke(null,tagged,3,slots)!=9)throw new AssertionError("server-relocated source box must be found by its unchanged portable identity");
        slots.set(10,packed.copy());
        if((int)sourceSlot.invoke(null,tagged,3,slots)!=-1)throw new AssertionError("duplicate portable identity must not authorize a source relocation");
        slots.set(10,ItemStack.EMPTY);slots.set(9,other);
        if((int)sourceSlot.invoke(null,tagged,3,slots)!=-1)throw new AssertionError("a different portable box must not replace the source");
        slots.set(9,packed);slots.set(3,new ItemStack(Items.APPLE));
        if((int)sourceSlot.invoke(null,tagged,3,slots)!=-1)throw new AssertionError("an unexpectedly occupied original slot must stop relocation");
        slots.set(3,ItemStack.EMPTY);
        if((int)sourceSlot.invoke(null,box(List.of()),3,slots)!=-1)throw new AssertionError("a source without a known portable identity cannot follow another box");
        slots.set(3,packed);
        if((int)sourceSlot.invoke(null,tagged,3,slots)!=3)throw new AssertionError("a source that remains in its original slot must still be accepted");
        var predicted=new ArrayList<ItemStack>(Collections.nCopies(27,ItemStack.EMPTY));
        predicted.set(0,new ItemStack(Items.STONE,64));predicted.set(1,custom.copy());
        var readback=predicted.stream().map(ItemStack::copy).toList();
        if(!GhastInventory.sameContents(predicted,readback))throw new AssertionError("exact whole-box readback rejected");
        var rollback=new ArrayList<>(readback);rollback.set(0,new ItemStack(Items.STONE,32));
        if(GhastInventory.sameContents(predicted,rollback))throw new AssertionError("partially rolled back box confirmed as the entire batch");
        var changed=new ArrayList<>(readback);changed.set(1,new ItemStack(Items.STONE));
        if(GhastInventory.sameContents(predicted,changed))throw new AssertionError("unchanged custom contents were not protected");
        Collections.swap(changed,0,1);
        if(GhastInventory.sameContents(predicted,changed))throw new AssertionError("different source slot contents accepted");
        data.putString("private","keep");
        tagged.set(DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(data));
        if((boolean)storage.invoke(null,tagged,materials))throw new AssertionError("unknown custom box should remain untouched");
        if(GhastMaterialWindow.startSlots(1)!=4 || GhastMaterialWindow.startSlots(2)!=5 || GhastMaterialWindow.startSlots(23)!=26
                || GhastMaterialWindow.startSlots(24)!=27 || GhastMaterialWindow.startSlots(51)!=27 || GhastMaterialWindow.startSlots(0)!=27)
            throw new AssertionError("direct-start space must cover each material type and three spare slots, capped at the existing large-project threshold");
        try{GhastMaterialWindow.startSlots(-1);throw new AssertionError("negative material palette accepted");}catch(IllegalArgumentException expected){}
        if(GhastMaterialWindow.receiptSlots(GhastMaterialWindow.startSlots(1))!=1)
            throw new AssertionError("a one-material project started without a usable receipt slot");
        if(GhastMaterialWindow.receiptSlots(3)!=1 || GhastMaterialWindow.receiptSlots(0)!=0 || GhastMaterialWindow.receiptSlots(10)!=7)
            throw new AssertionError("receipt capacity must use real backpack slots");
        System.out.println("Passed first-start empty capacity and resumed loose, boxed, mixed and custom material protection");
    }
}
