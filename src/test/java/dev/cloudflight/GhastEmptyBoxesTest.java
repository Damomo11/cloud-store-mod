package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.GhastEmptyBoxes;

public final class GhastEmptyBoxesTest {
    public static JsonObject row(){var r=new JsonObject();r.addProperty("itemId","minecraft:shulker_box");r.addProperty("itemKey","minecraft:shulker_box|"+"a".repeat(40));r.add("shulkerContents",new JsonArray());r.addProperty("nbtJson","null");r.addProperty("metaJson","{\"metadata\":0,\"components\":[],\"removeComponents\":null}");return r;}
    public static void main(String[] args){
        var r=row();if(!GhastEmptyBoxes.ordinary(r))throw new AssertionError("ordinary empty box not accepted");
        r.getAsJsonArray("shulkerContents").add(new JsonObject());if(GhastEmptyBoxes.ordinary(r))throw new AssertionError("filled box selected as empty");
        r=row();r.addProperty("metaJson","{\"components\":[{\"type\":\"custom_name\",\"data\":\"纪念\"}]}");if(GhastEmptyBoxes.ordinary(r))throw new AssertionError("named box selected");
        r=row();r.addProperty("nbtJson","{\"unknown\":true}");if(GhastEmptyBoxes.ordinary(r))throw new AssertionError("unknown NBT accepted");
        r=row();r.remove("metaJson");if(GhastEmptyBoxes.ordinary(r))throw new AssertionError("missing evidence accepted");
        r=row();r.addProperty("metaJson","broken");if(GhastEmptyBoxes.ordinary(r))throw new AssertionError("invalid metadata accepted");
        System.out.println("Passed exact empty-box fingerprint, filled/custom/unknown/missing metadata rejection");
    }
}
