package dev.cloudflight.building;

import java.util.*;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import static dev.cloudflight.building.SimClient.*;
import static dev.cloudflight.building.BuildSimEngine.check;

final class SimInventory {
    enum Fault { NONE, CANCEL_FIRST, CANCEL_SECOND, FULL_REFRESH, UNRELATED, PLAYER_SLOT, PICKUP, FOREIGN_CURSOR, WINDOW, GENERATION, DISCONNECT, LOST_SLOT, LOST_CURSOR }
    final BuildSimEngine sim;
    final Inventory slots=new Inventory(rider,new PlayerEquipment(rider));
    final InventoryMenu menu=new InventoryMenu(slots,false,rider);
    private final EmbeddedChannel wire=new EmbeddedChannel(GhastPacketTrace.handler(GhastBuilder::active));
    final List<Integer> clicks=new ArrayList<>();
    int lastSwapTick=-1,swaps;
    Fault fault=Fault.NONE;
    boolean predict;
    private int serverWindow;
    private long lastReply;
    SimInventory(BuildSimEngine sim){this.sim=sim;}
    void stock(int index,ItemStack stack){slots.setItem(index,stack.copy());rider.getInventory().setItem(index,stack.copy());}
    void swap(int slot,int hotbar){
        check(!sim.run.stock.inventory.merging(),"material switch during merge");
        check(lastSwapTick!=sim.run.ticks,"#444/#445: second SWAP at tick "+lastSwapTick+" into slot "+hotbar);
        lastSwapTick=sim.run.ticks;swaps++;
        swap(rider.inventoryMenu,slot,hotbar);sim.send(()->swap(menu,slot,hotbar));
    }
    private void swap(InventoryMenu window,int slot,int hotbar){
        var from=window.getSlot(slot);var to=window.getSlot(InventoryMenu.USE_ROW_SLOT_START+hotbar);
        var old=to.getItem();to.set(from.getItem());from.set(old);
    }
    void click(ServerboundContainerClickPacket packet){
        check(packet.containerId()==menu.containerId && packet.containerInput()==ContainerInput.PICKUP && packet.buttonNum()==0
            && packet.slotNum()>=9 && packet.slotNum()<45 && packet.changedSlots().isEmpty(),"invalid inventory request");
        int slot=packet.slotNum();clicks.add(slot);int number=clicks.size();
        if(predict)rider.inventoryMenu.clicked(slot,0,ContainerInput.PICKUP,rider);
        sim.send(()->{
            if(packet.containerId()!=serverWindow)return;
            if(fault==Fault.CANCEL_FIRST && number==1 || fault==Fault.CANCEL_SECOND && number==2){refresh();return;}
            boolean stale=packet.stateId()!=menu.getStateId();
            menu.clicked(slot,0,ContainerInput.PICKUP,rider);
            if(stale || fault==Fault.FULL_REFRESH){refresh();return;}
            if(fault==Fault.UNRELATED){
                slots.setItem(6,new ItemStack(Items.STONE_BUTTON,number));sendSlot(GhastInventory.inventorySlot(6));
                reply(new ClientboundSetPlayerInventoryPacket(7,slots.getItem(7).copy()));
            }
            if(fault==Fault.PLAYER_SLOT)reply(new ClientboundSetPlayerInventoryPacket(menu.getSlot(slot).getContainerSlot(),menu.getSlot(slot).getItem().copy()));
            else if(fault!=Fault.LOST_SLOT)sendSlot(slot);
            if(fault!=Fault.LOST_CURSOR && !packet.carriedItem().matches(menu.getCarried(),rider.connection.decoratedHashOpsGenenerator()))reply(new ClientboundSetCursorItemPacket(menu.getCarried().copy()));
            if(number!=1)return;
            if(fault==Fault.PICKUP){
                check(menu.getSlot(slot).getItem().isEmpty(),"no room for external pickup");
                menu.getSlot(slot).set(new ItemStack(Items.DIAMOND));sendSlot(slot);
            }
            if(fault==Fault.WINDOW){serverWindow=7;reply(new ClientboundOpenScreenPacket(serverWindow,MenuType.GENERIC_9x1,net.minecraft.network.chat.Component.literal("server menu")));}
            if(fault==Fault.GENERATION)deliver(GhastPacketTrace::generation);
            if(fault==Fault.DISCONNECT)deliver(()->{mc.player=null;set(rider,"connection",null);});
            if(fault==Fault.FOREIGN_CURSOR){
                var different=menu.getCarried().copy();different.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("foreign"));
                menu.setCarried(different);reply(new ClientboundSetCursorItemPacket(different.copy()));
            }
        });
    }
    private void sendSlot(int slot){reply(new ClientboundContainerSetSlotPacket(menu.containerId,menu.incrementStateId(),slot,menu.getSlot(slot).getItem().copy()));}
    private void refresh(){reply(new ClientboundContainerSetContentPacket(menu.containerId,menu.incrementStateId(),menu.getItems().stream().map(ItemStack::copy).toList(),menu.getCarried().copy()));}
    private void deliver(Runnable action){
        lastReply=Math.max(lastReply,time+Math.max(1,sim.delay()));sim.later((int)(lastReply-time),action);
    }
    private void reply(Packet<?> packet){
        deliver(()->{
            receive(packet);
            if(packet instanceof ClientboundContainerSetSlotPacket update)rider.inventoryMenu.setItem(update.getSlot(),update.getStateId(),update.getItem());
            else if(packet instanceof ClientboundSetPlayerInventoryPacket update)rider.getInventory().setItem(update.slot(),update.contents());
            else if(packet instanceof ClientboundSetCursorItemPacket update)rider.inventoryMenu.setCarried(update.contents());
            else if(packet instanceof ClientboundContainerSetContentPacket update)rider.inventoryMenu.initializeContents(update.stateId(),update.items(),update.carriedItem());
            else if(packet instanceof ClientboundOpenScreenPacket){rider.containerMenu=ChestMenu.oneRow(serverWindow,rider.getInventory());openScreen();}
            if(GhastPacketTrace.applied(rider.connection,packet))GhastBuilder.inventoryReceipt(packet);
        });
    }
    void receive(Packet<?> packet){wire.writeInbound(packet);wire.readInbound();}
}
