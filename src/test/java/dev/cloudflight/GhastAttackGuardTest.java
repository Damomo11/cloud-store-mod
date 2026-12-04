package dev.cloudflight;

import dev.cloudflight.building.GhastPacketTrace;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.world.InteractionHand;

public final class GhastAttackGuardTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args) {
        var active=new AtomicBoolean();var channel=new EmbeddedChannel(GhastPacketTrace.handler(active::get));
        var manual=new ServerboundAttackPacket(-827549536);
        check(channel.writeOutbound(manual) && channel.readOutbound()==manual,"normal manual attack changed while inactive");
        active.set(true);
        for(int id:new int[]{-827549536,25}) {
            var promise=channel.writeAndFlush(new ServerboundAttackPacket(id));channel.runPendingTasks();
            check(promise.isSuccess() && channel.readOutbound()==null,"entity attack escaped automatic construction guard");
        }
        var mount=new ServerboundInteractPacket(-827549536,InteractionHand.OFF_HAND,null,false);
        check(channel.writeOutbound(mount) && channel.readOutbound()==mount,"mounting interaction was blocked");
        var keepalive=new ServerboundKeepAlivePacket(123);
        check(channel.writeOutbound(keepalive) && channel.readOutbound()==keepalive,"unrelated connection traffic changed");
        active.set(false);var restored=new ServerboundAttackPacket(-827549536);
        check(channel.writeOutbound(restored) && channel.readOutbound()==restored,"manual attack not restored after stop");
        channel.finishAndReleaseAll();
        System.out.println("Passed real Netty attack rejection, negative entity IDs, mounting, keepalive and inactive pass-through checks");
    }
}
