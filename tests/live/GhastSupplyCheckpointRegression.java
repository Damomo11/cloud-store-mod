import java.nio.file.*;import java.util.*;import com.google.gson.*;
import dev.cloudflight.building.*;

/** Standalone supply objects only: no controller assignment, tick, orders or inventory operations. */
public final class GhastSupplyCheckpointRegression {
    public static void run(Path out)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("Run between construction projects");
        var source=new GhastSupply(Map.of(),false).checkpoint();
        if(!source.has("partialBatches") || !source.has("fatal"))throw new IllegalStateException("Complete0.10.8 required");
        source.addProperty("stage","receive");source.addProperty("partialBatches",2);source.addProperty("fatal","测试失败回执");
        var recovered=GhastSupply.recover(source).checkpoint();
        if(recovered.get("partialBatches").getAsInt()!=2 || !recovered.get("fatal").getAsString().equals("测试失败回执"))
            throw new AssertionError("Recovery discarded failure or retry bound");
        int rejected=0;
        for(String number:List.of("-1","4","4294967296","0.5")) {
            var invalid=source.deepCopy();invalid.add("partialBatches",JsonParser.parseString(number));
            try{GhastSupply.recover(invalid);throw new AssertionError("Invalid recovery count accepted");}catch(IllegalStateException expected){rejected++;}
        }
        var invalid=source.deepCopy();invalid.add("fatal",new JsonArray());
        try{GhastSupply.recover(invalid);throw new AssertionError("Invalid failure receipt accepted");}catch(IllegalStateException expected){rejected++;}
        var legacy=source.deepCopy();legacy.remove("partialBatches");legacy.remove("fatal");
        var old=GhastSupply.recover(legacy).checkpoint();if(old.get("partialBatches").getAsInt()!=0 || !old.get("fatal").getAsString().isEmpty())throw new AssertionError("Legacy checkpoint rejected");
        var report=Map.of("at",java.time.Instant.now().toString(),"result","passed","retryCountPreserved",true,"failureReceiptPreserved",true,
            "invalidStatesRejected",rejected,"legacySupported",true,"ordersSubmitted",0,"physicalBlockChanges",0,"standaloneFixture",true);
        Files.writeString(out.resolve("supply-checkpoint-regression.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));
    }
}
