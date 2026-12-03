package dev.cloudflight;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import dev.cloudflight.building.GhastQuote;
import java.util.Map;

public final class GhastQuoteTest {
    public static void main(String[] args) {
        String cobble="minecraft:cobblestone", obsidian="minecraft:obsidian";
        JsonArray quoted=JsonParser.parseString("[{\"itemId\":\"minecraft:cobblestone\",\"amount\":667},{\"itemId\":\"minecraft:obsidian\",\"amount\":2}]").getAsJsonArray();
        var demand=Map.of(cobble,730L,obsidian,131L);
        if(!GhastQuote.current(quoted,demand,Map.of(cobble,63L,obsidian,129L)))throw new AssertionError("matching quote was invalidated");
        if(GhastQuote.current(quoted,demand,Map.of(cobble,48L,obsidian,129L)))throw new AssertionError("late consumption must re-quote, not manufacture a 15-item shortage");
        if(GhastQuote.current(quoted,demand,Map.of(cobble,78L,obsidian,129L)))throw new AssertionError("late delivery must recompute net demand");
        if(GhastQuote.current(quoted,demand,Map.of(cobble,63L,obsidian,128L)))throw new AssertionError("every requested material must match");
        if(!GhastQuote.current(new JsonArray(),demand,Map.of(cobble,731L,obsidian,131L)))throw new AssertionError("inventory can cover all demand");
        if(GhastQuote.current(new JsonArray(),demand,Map.of()))throw new AssertionError("missing preview is not stock coverage");
        try {
            GhastQuote.current(JsonParser.parseString("[{\"itemId\":\"minecraft:cobblestone\",\"amount\":-1}]").getAsJsonArray(),demand,Map.of());
            throw new AssertionError("invalid negative allocation accepted");
        } catch(IllegalArgumentException expected) {}
        System.out.println("Passed quoted net-demand coverage, late consumption/delivery and invalid preview checks");
    }
}
