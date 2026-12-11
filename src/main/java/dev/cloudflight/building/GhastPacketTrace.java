package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;

import io.netty.channel.*;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.*;

/** Construction trace and attack guard. World-dependent packet inspection stays on the client thread. */
public final class GhastPacketTrace {
    private static final ConcurrentLinkedQueue<Object> incoming=new ConcurrentLinkedQueue<>();
    private static volatile Object connection;
    private static volatile long epoch;
    private static final int MAX_PENDING=65536;
    private static volatile boolean overflowed;
    private static final java.util.Map<Object,Long> epochs=new java.util.IdentityHashMap<>();
    public static synchronized void generation(){epoch++;incoming.clear();epochs.clear();overflowed=false;}
    static long epoch(){return epoch;}
    static boolean overflowed(){return overflowed;}
    static synchronized boolean pendingInventory(int window,int from,int to){
        int source=GhastInventory.inventorySlot(from),target=GhastInventory.inventorySlot(to);
        for(var packet:epochs.keySet()){
            if(packet instanceof ClientboundSetCursorItemPacket || packet instanceof ClientboundOpenScreenPacket || packet instanceof ClientboundContainerClosePacket
                || packet instanceof ClientboundContainerSetContentPacket content && content.containerId()==window
                || packet instanceof ClientboundContainerSetSlotPacket slot && slot.getContainerId()==window && (slot.getSlot()==source || slot.getSlot()==target)
                || packet instanceof ClientboundSetPlayerInventoryPacket playerSlot && (playerSlot.slot()==from || playerSlot.slot()==to))return true;
        }
        return false;
    }
    public static synchronized boolean applied(Object listener,Object packet){
        Long received=epochs.remove(packet);
        return received!=null&&received==epoch&&Minecraft.getInstance().getConnection()==listener&&GhastBuilder.active();
    }
    public static void worldApplied(Object listener,net.minecraft.network.protocol.Packet<?> packet){
        if(!applied(listener,packet))return;
        if(packet instanceof ClientboundBlockUpdatePacket single)GhastBuilder.blockEcho(single.getPos(),single.getBlockState());
        else if(packet instanceof ClientboundSectionBlocksUpdatePacket section)section.runUpdates(GhastBuilder::blockEcho);
        else if(packet instanceof ClientboundLevelChunkWithLightPacket chunk)GhastBuilder.chunkSnapshot(MinecraftCompat.chunkX(chunk),MinecraftCompat.chunkZ(chunk));
    }
    private static synchronized void receive(BooleanSupplier active,Object packet){
        if(active.getAsBoolean())mark(packet);
    }
    private static void mark(Object packet){
        if(overflowed)return;
        if(packet instanceof ClientboundBundlePacket bundle){
            for(var child:bundle.subPackets())mark(child);
            return;
        }
        boolean inventory=packet instanceof ClientboundContainerSetContentPacket || packet instanceof ClientboundContainerSetSlotPacket
            || packet instanceof ClientboundSetCursorItemPacket || packet instanceof ClientboundSetPlayerInventoryPacket
            || packet instanceof ClientboundOpenScreenPacket || packet instanceof ClientboundContainerClosePacket;
        if(inventory || packet instanceof ClientboundBlockUpdatePacket || packet instanceof ClientboundSectionBlocksUpdatePacket
                || packet instanceof ClientboundLevelChunkWithLightPacket){
            epochs.put(packet,epoch);
            if(epochs.size()==MAX_PENDING){
                var types=new java.util.TreeMap<String,Integer>();
                for(var pending:epochs.keySet())types.merge(pending.getClass().getSimpleName(),1,Integer::sum);
                overflowed=true;
                GhastBuilder.record("packet_trace_overflow",Map.of("epoch",epoch,"pendingHighWater",epochs.size(),"packetTypes",types));
            }
        }
        if(packet instanceof ClientboundSetPassengersPacket || packet instanceof ClientboundRemoveEntitiesPacket
                || packet instanceof ClientboundDamageEventPacket damage && GhastBuilder.tracesEntity(damage.entityId())
                || packet instanceof ClientboundSetEntityDataPacket data && GhastBuilder.tracesEntity(data.id()))incoming.add(packet);
    }
    private GhastPacketTrace() {}
    public static void install() throws Exception {
        var net=Minecraft.getInstance().getConnection().getConnection();
        if(connection==net)return;
        Field field=net.getClass().getDeclaredField("channel");field.setAccessible(true);
        Channel channel=(Channel)field.get(net);
        channel.eventLoop().submit(()->bind(net,channel.pipeline())).sync();
    }
    static synchronized void bind(Object net,ChannelPipeline pipeline){
        if(pipeline.get("tsl_build_trace")==null)pipeline.addBefore("packet_handler","tsl_build_trace",handler(()->GhastBuilder.active() && connection==net));
        connection=net;
        incoming.clear();
    }
    public static ChannelDuplexHandler handler(BooleanSupplier active) {
        return new ChannelDuplexHandler() {
                private Boolean lastShift;
                @Override public void channelRead(ChannelHandlerContext ctx,Object msg)throws Exception {
                    receive(active,msg);
                    super.channelRead(ctx,msg);
                }
                @Override public void write(ChannelHandlerContext ctx,Object msg,ChannelPromise promise)throws Exception {
                    if(active.getAsBoolean()) {
                        if(msg instanceof ServerboundAttackPacket p) {
                            GhastBuilder.record("entity_attack_blocked",Map.of("entityId",p.entityId(),"reason","自动施工不发送实体攻击"));
                            promise.setSuccess();return;
                        }
                        if(msg instanceof ServerboundUseItemOnPacket p) {
                            GhastBuilder.record("place_packet",Map.of("clicked",MinecraftCompat.hit(p).getBlockPos().toShortString(),
                                "face",MinecraftCompat.hit(p).getDirection().name(),"hand",MinecraftCompat.hand(p).name(),"sequenceId",MinecraftCompat.sequence(p)));
                        }
                        else if(msg instanceof ServerboundPlayerActionPacket p) GhastBuilder.record("action_packet",Map.of("pos",p.getPos().toShortString(),"action",p.getAction().name()));
                        else if(msg instanceof ServerboundContainerClickPacket p) GhastBuilder.record("container_packet",Map.of("packet",p.toString().substring(0,Math.min(180,p.toString().length()))));
                        else if(msg instanceof ServerboundInteractPacket p) GhastBuilder.record("entity_interact",Map.of("entityId",p.entityId(),"hand",String.valueOf(p.hand()),"secondary",p.usingSecondaryAction()));
                        else if(msg instanceof ServerboundPlayerInputPacket p && (lastShift==null || lastShift!=p.input().shift())) {
                            lastShift=p.input().shift();
                            GhastBuilder.record("riding_shift_input",Map.of("shift",lastShift,"input",p.input().toString()));
                        }
                    }
                    super.write(ctx,msg,promise);
                }
            };
    }
    public static void drain() {
        if(overflowed)throw new IllegalStateException("施工回执追踪积压达到 "+MAX_PENDING+"，已停止新增施工，请重新核对现场、背包与原单");
        for(Object p;(p=incoming.poll())!=null;) {
            if(p instanceof ClientboundSetPassengersPacket s)GhastBuilder.record("server_passengers",Map.of("vehicleEntityId",s.getVehicle(),"passengerEntityIds",s.getPassengers()));
            if(p instanceof ClientboundRemoveEntitiesPacket r)GhastBuilder.record("server_entities_removed",Map.of("entityIds",MinecraftCompat.removedEntities(r)));
            if(p instanceof ClientboundDamageEventPacket d)GhastBuilder.mountDamage(d.entityId(),d.getSource(Minecraft.getInstance().level),d.sourceCauseId(),d.sourceDirectId());
            if(p instanceof ClientboundSetEntityDataPacket d)GhastBuilder.record("mount_entity_data",Map.of("entityId",d.id(),"values",d.packedItems().toString()));
        }
    }
}
