package net.fabricmc.fabric.api.client.event.lifecycle.v1;
import java.util.*;import java.util.function.Consumer;import net.minecraft.client.Minecraft;
public class ClientTickEvents {public static final Event START_CLIENT_TICK=new Event();public static class Event {public List<Consumer<Minecraft>> listeners=new ArrayList<>();public void register(Consumer<Minecraft> f){listeners.add(f);}public void fire(){for(var f:listeners)f.accept(Minecraft.getInstance());}}}
