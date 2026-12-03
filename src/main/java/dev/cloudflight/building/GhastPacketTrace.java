package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;

import io.netty.channel.*;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.*;

/** Passive packet tap. Packet payloads related to placement enter a client-thread queue. */
public final class GhastPacketTrace {
    private static final ConcurrentLinkedQueue<Object> incoming=new ConcurrentLinkedQueue<>();
    private static Object connection;
    private GhastPacketTrace() {}
    public static void install() throws Exception {
        var net=Minecraft.getInstance().getConnection().getConnection();
        if(connection==net)return;
        Field field=net.getClass().getDeclaredField("channel");field.setAccessible(true);
        Channel channel=(Channel)field.get(net);
        channel.eventLoop().submit(() -> {
            if(channel.pipeline().get("tsl_build_trace")==null)channel.pipeline().addBefore("packet_handler","tsl_build_trace",new ChannelDuplexHandler() {
                private Boolean lastShift;
                @Override public void channelRead(ChannelHandlerContext ctx,Object msg)throws Exception {
                    if(GhastBuilder.active() && (msg instanceof ClientboundBlockUpdatePacket || msg instanceof ClientboundSectionBlocksUpdatePacket
                            || msg instanceof ClientboundContainerSetContentPacket || msg instanceof ClientboundContainerSetSlotPacket
                            || msg instanceof ClientboundSetPassengersPacket || msg instanceof ClientboundRemoveEntitiesPacket))incoming.add(msg);
                    super.channelRead(ctx,msg);
                }
                @Override public void write(ChannelHandlerContext ctx,Object msg,ChannelPromise promise)throws Exception {
                    if(GhastBuilder.active()) {
                        if(msg instanceof ServerboundUseItemOnPacket p) {
                            var player=Minecraft.getInstance().player;
                            String held=player==null?"offline":player.getItemInHand(MinecraftCompat.hand(p)).toString();
                            GhastBuilder.record("place_packet",Map.of("clicked",MinecraftCompat.hit(p).getBlockPos().toShortString(),
                                "face",MinecraftCompat.hit(p).getDirection().name(),"hand",MinecraftCompat.hand(p).name(),"sequenceId",MinecraftCompat.sequence(p),
                                "clientHeldAtWrite",held,"clientSlotAtWrite",player==null?-1:player.getInventory().getSelectedSlot()));
                        }
                        else if(msg instanceof ServerboundPlayerActionPacket p) GhastBuilder.record("action_packet",Map.of("pos",p.getPos().toShortString(),"action",p.getAction().name()));
                        else if(msg instanceof ServerboundContainerClickPacket p) GhastBuilder.record("container_packet",Map.of("packet",p.toString().substring(0,Math.min(180,p.toString().length()))));
                        else if(msg instanceof ServerboundPlayerInputPacket p && (lastShift==null || lastShift!=p.input().shift())) {
                            lastShift=p.input().shift();
                            GhastBuilder.record("riding_shift_input",Map.of("shift",lastShift,"input",p.input().toString()));
                        }
                    }
                    super.write(ctx,msg,promise);
                }
            });
        }).sync();
        connection=net;
        incoming.clear();
    }
    public static void drain() {
        for(Object p;(p=incoming.poll())!=null;) {
            if(p instanceof ClientboundBlockUpdatePacket b)GhastBuilder.blockEcho(b.getPos(),b.getBlockState());
            if(p instanceof ClientboundSectionBlocksUpdatePacket s)s.runUpdates(GhastBuilder::blockEcho);
            if(p instanceof ClientboundContainerSetContentPacket c)GhastInventory.acknowledge(c.containerId(),c.stateId());
            if(p instanceof ClientboundContainerSetSlotPacket s)GhastInventory.acknowledge(s.getContainerId(),s.getStateId());
            if(p instanceof ClientboundSetPassengersPacket s)GhastBuilder.record("server_passengers",Map.of("vehicleEntityId",s.getVehicle(),"passengerEntityIds",s.getPassengers()));
            if(p instanceof ClientboundRemoveEntitiesPacket r)GhastBuilder.record("server_entities_removed",Map.of("entityIds",MinecraftCompat.removedEntities(r)));
        }
    }
}
