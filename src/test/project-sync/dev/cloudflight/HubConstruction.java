package dev.cloudflight;
import com.google.gson.JsonObject;
public final class HubConstruction {
    public String qq="123456789";
    public JsonObject preferences(){var value=new JsonObject();value.addProperty("qq",qq);return value;}
}
