package net.minecraft.client.player;
import net.minecraft.world.entity.Entity;import com.mojang.authlib.GameProfile;
public class LocalPlayer extends Entity {
 public ClientInput input=new ClientInput();public net.minecraft.client.multiplayer.ClientPacketListener connection=new net.minecraft.client.multiplayer.ClientPacketListener();public float health=20;public double range=6.5;
 public GameProfile getGameProfile(){return null;}public float getHealth(){return health;}public double blockInteractionRange(){return range;}public boolean onGround(){return true;}
}
