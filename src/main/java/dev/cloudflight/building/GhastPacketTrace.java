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
    private static final java.util.Map<Object,Long> epochs=new java.util.IdentityHashMap<>();
    public static synchronized void generation(){epoch++;incoming.clear();epochs.clear();}
    static long epoch(){return epoch;}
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
        if(active.getAsBoolean())mark(packet,epoch);
    }
    private static void mark(Object packet,long generation){
        if(packet instanceof ClientboundBundlePacket bundle){
            for(var child:bundle.subPackets())mark(child,generation);
            return;
        }
        boolean inventory=packet instanceof ClientboundContainerSetContentPacket || packet instanceof ClientboundContainerSetSlotPacket
            || packet instanceof ClientboundSetCursorItemPacket || packet instanceof ClientboundSetPlayerInventoryPacket
            || packet instanceof ClientboundOpenScreenPacket || packet instanceof ClientboundContainerClosePacket;
        if(inventory || packet instanceof ClientboundBlockUpdatePacket || packet instanceof ClientboundSectionBlocksUpdatePacket
                || packet instanceof ClientboundLevelChunkWithLightPacket){
            if(epochs.size()>=65536){epochs.clear();epoch++;}
            epochs.put(packet,generation);
        }
        if(packet instanceof ClientboundContainerSetContentPacket || packet instanceof ClientboundContainerSetSlotPacket
                || packet instanceof ClientboundSetPassengersPacket || packet instanceof ClientboundRemoveEntitiesPacket
                || packet instanceof ClientboundDamageEventPacket damage && GhastBuilder.tracesEntity(damage.entityId())
                || packet instanceof ClientboundSetEntityDataPacket data && GhastBuilder.tracesEntity(data.id()))incoming.add(packet);
    }
    private GhastPacketTrace() {}
    public static void install() throws Exception {
        var net=Minecraft.getInstance().getConnection().getConnection();
        if(connection==net)return;
        Field field=net.getClass().getDeclaredField("channel");field.setAccessible(true);
        Channel channel=(Channel)field.get(net);
        channel.eventLoop().submit(() -> {
            if(channel.pipeline().get("tsl_build_trace")==null)channel.pipeline().addBefore("packet_handler","tsl_build_trace",handler(()->GhastBuilder.active()&&connection==net));
        }).sync();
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
                            var player=Minecraft.getInstance().player;
                            String held=player==null?"offline":player.getItemInHand(MinecraftCompat.hand(p)).toString();
                            GhastBuilder.record("place_packet",Map.of("clicked",MinecraftCompat.hit(p).getBlockPos().toShortString(),
                                "face",MinecraftCompat.hit(p).getDirection().name(),"hand",MinecraftCompat.hand(p).name(),"sequenceId",MinecraftCompat.sequence(p),
                                "clientHeldAtWrite",held,"clientSlotAtWrite",player==null?-1:player.getInventory().getSelectedSlot()));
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
        for(Object p;(p=incoming.poll())!=null;) {
            if(p instanceof ClientboundContainerSetContentPacket c)GhastInventory.acknowledge(c.containerId(),c.stateId());
            if(p instanceof ClientboundContainerSetSlotPacket s)GhastInventory.acknowledge(s.getContainerId(),s.getStateId());
            if(p instanceof ClientboundSetPassengersPacket s)GhastBuilder.record("server_passengers",Map.of("vehicleEntityId",s.getVehicle(),"passengerEntityIds",s.getPassengers()));
            if(p instanceof ClientboundRemoveEntitiesPacket r)GhastBuilder.record("server_entities_removed",Map.of("entityIds",MinecraftCompat.removedEntities(r)));
            if(p instanceof ClientboundDamageEventPacket d)GhastBuilder.mountDamage(d.entityId(),d.getSource(Minecraft.getInstance().level),d.sourceCauseId(),d.sourceDirectId());
            if(p instanceof ClientboundSetEntityDataPacket d)GhastBuilder.record("mount_entity_data",Map.of("entityId",d.id(),"values",d.packedItems().toString()));
        }
    }
}
