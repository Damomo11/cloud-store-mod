package net.minecraft.client.multiplayer;
import java.util.*;import net.minecraft.network.protocol.Packet;
public class ClientPacketListener {public final List<Packet<?>> packets=new ArrayList<>();public boolean fail;public void send(Packet<?> p){if(fail)throw new IllegalStateException("connection unavailable");packets.add(p);}}
