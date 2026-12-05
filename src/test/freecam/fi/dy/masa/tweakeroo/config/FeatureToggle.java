package fi.dy.masa.tweakeroo.config;
import net.minecraft.client.Minecraft;import fi.dy.masa.tweakeroo.util.CameraEntity;
public enum FeatureToggle {TWEAK_FREE_CAMERA;public boolean enabled,failNext;public int starts;
 public boolean getBooleanValue(){return enabled;}public void setBooleanValue(boolean v){if(failNext){failNext=false;throw new IllegalStateException("test toggle failed");}enabled=v;var mc=Minecraft.getInstance();if(v){starts++;CameraEntity.camera=new net.minecraft.world.entity.Entity();mc.setCameraEntity(CameraEntity.camera);}else{mc.setCameraEntity(mc.player);CameraEntity.camera=null;}}
}
