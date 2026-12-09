package dev.cloudflight;
import com.google.gson.*;
public final class HubConstruction {
 public final JsonObject prefs=new JsonObject(),bot=new JsonObject();public String bound="",pending="";
 public int minutes=5;public boolean alerts,busy;
 public String status(){return "fixture";}public JsonObject preferences(){return prefs.deepCopy();}public JsonObject bot(){return bot.deepCopy();}
 public String code(){return pending;}public String candidate(){return bound;}public boolean busy(){return busy;}public int revision(){return 0;}
 public void bind(String qq){if(!qq.matches("[1-9][0-9]{4,11}"))throw new IllegalArgumentException("QQ");bound=qq;pending="1234ABCD";}
 public void unbind(){bound="";}public void refresh(){}
 public void configure(boolean flag,int time){if(time<1)throw new IllegalArgumentException("一分钟");alerts=flag;minutes=time;}
}
