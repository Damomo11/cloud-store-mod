package net.minecraft.client.player;
import net.minecraft.world.entity.Entity;import net.minecraft.client.multiplayer.ClientLevel;import com.mojang.authlib.GameProfile;
public class RemotePlayer extends Entity {public RemotePlayer(ClientLevel level,GameProfile profile){}public boolean isSpectator(){return false;}}
