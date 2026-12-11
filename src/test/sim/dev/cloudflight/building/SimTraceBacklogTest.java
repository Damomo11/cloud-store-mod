package dev.cloudflight.building;

import io.netty.channel.embedded.EmbeddedChannel;
import java.util.List;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimTraceBacklogTest {
    private static void receive(EmbeddedChannel channel,Object packet){
        check(channel.writeInbound(packet) && channel.readInbound()==packet,"trace consumed network traffic");
    }
    static void run()throws Throwable{
        var sim=new BuildSimEngine("trace_backlog",1,10);blueprint.put(new BlockPos(0,64,0),Blocks.STONE.defaultBlockState());sim.start();
        GhastPacketTrace.generation();long epoch=GhastPacketTrace.epoch();var listener=rider.connection;
        var channel=bind(listener);
        for(int index=0;index<70_000;index++){
            Object packet=index%2==0?new ClientboundSetCursorItemPacket(ItemStack.EMPTY):new ClientboundBlockUpdatePacket(BlockPos.ZERO,Blocks.STONE.defaultBlockState());receive(channel,packet);
            check(GhastPacketTrace.applied(listener,packet) && !GhastPacketTrace.applied(listener,packet),"receipt not consumed once");
        }
        check(!GhastPacketTrace.overflowed() && GhastPacketTrace.epoch()==epoch,"normal consumption affected generation or capacity");
        var first=new ClientboundBlockUpdatePacket(BlockPos.ZERO,Blocks.STONE.defaultBlockState());receive(channel,first);
        for(int index=1;index<65_534;index++)receive(channel,new ClientboundSetCursorItemPacket(ItemStack.EMPTY));
        check(!GhastPacketTrace.overflowed(),"premature overflow");
        var lastBlock=new ClientboundBlockUpdatePacket(BlockPos.ZERO,Blocks.DIRT.defaultBlockState());
        var lastCursor=new ClientboundSetCursorItemPacket(ItemStack.EMPTY);var dropped=new ClientboundSetCursorItemPacket(ItemStack.EMPTY);
        receive(channel,new ClientboundBundlePacket(List.of(lastBlock,lastCursor,dropped)));
        check(GhastPacketTrace.overflowed() && GhastPacketTrace.epoch()==epoch && sim.count("packet_trace_overflow")==1
            && Integer.valueOf(65_536).equals(sim.journal.overflow.get("pendingHighWater"))
            && Map.of("ClientboundBlockUpdatePacket",2,"ClientboundSetCursorItemPacket",65_534).equals(sim.journal.overflow.get("packetTypes")),"missing true backlog evidence: "+sim.journal.overflow);
        check(GhastPacketTrace.applied(listener,lastBlock) && GhastPacketTrace.applied(listener,lastCursor) && !GhastPacketTrace.applied(listener,dropped),"overflow invalidated in-flight bundle receipts");
        sim.tick();check(sim.run.phase().equals("paused") && sim.run.status.contains("重新核对") && sim.attempts==0 && sim.orders.isEmpty(),"builder did not stop on overflow");
        var fresh=allocate(ClientPacketListener.class);set(rider,"connection",fresh);
        try{
            GhastPacketTrace.generation();field(GhastBuilder.class,"running").set(null,true);
            var next=bind(fresh);
            check(GhastPacketTrace.epoch()==epoch+1 && !GhastPacketTrace.overflowed() && !GhastPacketTrace.applied(fresh,first),"old receipt crossed a real generation");
            receive(channel,dropped);check(!GhastPacketTrace.applied(fresh,dropped) && !GhastPacketTrace.applied(listener,dropped),"old channel admitted a late packet");
            receive(next,lastCursor);check(GhastPacketTrace.applied(fresh,lastCursor),"new connection lost its receipts");next.finishAndReleaseAll();
        }finally{channel.finishAndReleaseAll();set(rider,"connection",listener);GhastPacketTrace.generation();}
        System.out.println("Trace: 70000 consumed; 65536 pending, bundle boundary, pause and old connection rejection PASS");
    }
    private static EmbeddedChannel bind(Object connection){
        var channel=new EmbeddedChannel();channel.pipeline().addLast("packet_handler",new io.netty.channel.ChannelInboundHandlerAdapter());
        GhastPacketTrace.bind(connection,channel.pipeline());return channel;
    }
}
