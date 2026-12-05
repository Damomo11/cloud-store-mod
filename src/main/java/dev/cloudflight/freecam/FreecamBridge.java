package dev.cloudflight.freecam;

import java.lang.reflect.*;

/** Optional mods retain their own camera, hotkeys and preferences; Hub observes and toggles that same state. */
public final class FreecamBridge {
    private final String kind;
    private Object toggle;
    private Method enabled,camera,change;
    private String failure="";
    private boolean loaded,linked;
    public FreecamBridge(String kind){this.kind=kind;}
    public String name(){return kind;}
    public String failure(){return failure;}
    private boolean load(){
        if(loaded)return linked;loaded=true;
        try{
            if(kind.equals("Tweakeroo")){
                toggle=Class.forName("fi.dy.masa.tweakeroo.config.FeatureToggle").getField("TWEAK_FREE_CAMERA").get(null);
                enabled=toggle.getClass().getMethod("getBooleanValue");change=toggle.getClass().getMethod("setBooleanValue",boolean.class);
                camera=Class.forName("fi.dy.masa.tweakeroo.util.CameraEntity").getMethod("getCamera");
            }else{
                var state=Class.forName("com.souloutplus.camera.CameraState");enabled=state.getMethod("isSoulOut");camera=state.getMethod("getCamera");change=state.getMethod("toggle");
            }
            linked=true;return true;
        }catch(ReflectiveOperationException|LinkageError e){failed(e);return false;}
    }
    private void failed(Throwable error){while(error.getCause()!=null)error=error.getCause();failure=kind+" 出窍接口不可用 · "+error.getClass().getSimpleName()+" · "+String.valueOf(error.getMessage());}
    public boolean active(Object currentCamera){
        if(!load())return false;
        try{return Boolean.TRUE.equals(enabled.invoke(toggle))&&currentCamera!=null&&camera.invoke(null)==currentCamera;}
        catch(ReflectiveOperationException|LinkageError e){failed(e);return false;}
    }
    public boolean enabled(){
        if(!load())return false;
        try{return Boolean.TRUE.equals(enabled.invoke(toggle));}
        catch(ReflectiveOperationException|LinkageError e){failed(e);return false;}
    }
    public void toggle(){
        if(!load())throw new IllegalStateException(failure);
        try{if(toggle==null)change.invoke(null);else change.invoke(toggle,!Boolean.TRUE.equals(enabled.invoke(toggle)));failure="";}
        catch(ReflectiveOperationException|LinkageError e){failed(e);throw new IllegalStateException(failure,e);}
    }
}
