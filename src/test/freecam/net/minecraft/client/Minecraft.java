package net.minecraft.client;
import net.minecraft.client.player.LocalPlayer;import net.minecraft.client.multiplayer.*;import net.minecraft.world.entity.Entity;import net.minecraft.world.phys.HitResult;
public class Minecraft {
 private static final Minecraft INSTANCE=new Minecraft();public static Minecraft getInstance(){return INSTANCE;}
 public LocalPlayer player;public ClientLevel level;public Object gameMode=new Object(),screen;public HitResult hitResult;public Entity crosshairPickEntity;public boolean smartCull=true;public Options options=new Options();private Entity camera;
 public Entity getCameraEntity(){return camera;}public void setCameraEntity(Entity e){camera=e;}public ClientPacketListener getConnection(){return player==null?null:player.connection;}
 public static class Key {public boolean down;public boolean isDown(){return down;}}
 public static class Setting {public Integer get(){return 12;}}
 public static class Options {
  public Key keyUp=new Key(),keyDown=new Key(),keyLeft=new Key(),keyRight=new Key(),keyJump=new Key(),keyShift=new Key(),keySprint=new Key();private CameraType type=CameraType.THIRD_PERSON_BACK;
  public CameraType getCameraType(){return type;}public void setCameraType(CameraType v){type=v;}public Setting renderDistance(){return new Setting();}
 }
}
