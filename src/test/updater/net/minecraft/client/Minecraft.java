package net.minecraft.client;
/** Main-menu fixture: no player, no world and no real client. */
public class Minecraft {
 private static final Minecraft INSTANCE=new Minecraft();
 public Object player;public final Gui gui=new Gui();
 public static Minecraft getInstance(){return INSTANCE;}
 public void execute(Runnable callback){callback.run();}
 public static class Gui {public final Hud hud=new Hud();}
 public static class Hud {public Chat getChat(){return new Chat();}}
 public static class Chat {public void addClientSystemMessage(net.minecraft.network.chat.Component c){}}
}
