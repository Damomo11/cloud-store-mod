package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.BuildCloudEvents;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipFile;

public final class BuildDebugLogTest {
    public static void run(Path root)throws Exception{
        var journal=new GhastBuildJournal(root);
        var dir=journal.directory();
        journal.event("zone_transit_continued",Map.of("at",List.of(1,2,3),"sequence",99));
        journal.flush();
        if(Files.exists(dir.resolve("debug-000001.jsonl.gz")))throw new AssertionError("trace without opt-in");
        var events=new ArrayList<JournalEvents.Event>();
        JournalEvents.read(dir,0,events::add);
        var event=JsonParser.parseString(events.getFirst().data()).getAsJsonObject();
        var time=event.get("at").getAsString();
        java.time.Instant.parse(time);
        if(event.get("sequence").getAsInt()!=1)throw new AssertionError("sequence clobbered");
        event.add("at",event.remove("detail_at"));
        var restored=BuildCloudEvents.journalRow(event.toString(),time);
        if(!restored.get("at").getAsString().equals(time)||restored.getAsJsonArray("position").size()!=3)
            throw new AssertionError("historical transit timestamp lost");
        try(var writer=Executors.newSingleThreadExecutor()){
            var trace=new BuildDebugLog(dir,writer,1600);
            for(int i=1;i<=75;i++)trace.submit(new LinkedHashMap<>(Map.of("tick",i,"phase","fly","token","secret-never-export","goal",List.of(3,4,5))));
            writer.submit(trace::flush).get();
            if(!trace.error().isEmpty())throw new AssertionError(trace.error());
            var broken=new BuildDebugLog(root.resolve("missing"),writer,100);
            broken.submit(new LinkedHashMap<>(Map.of("tick",1)));
            writer.submit(broken::flush).get();
            if(broken.error().isEmpty())throw new AssertionError("missing debug output failure");
        }
        journal.close();
        if(!journal.failure().isEmpty())throw new AssertionError(journal.failure());
        var zip=BuildProjectHistory.export(root.resolve("debug.zip"),new JsonObject(),List.of(dir),root.resolve("no-events"));
        int tick=0,parts=0;
        try(var archive=new ZipFile(zip.toFile())){
            for(var entry:Collections.list(archive.entries()))if(entry.getName().contains("/debug-")){
                parts++;
                String text=new String(archive.getInputStream(entry).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                if(text.contains("secret-never-export"))throw new AssertionError("unredacted trace");
                for(var line:text.lines().toList())if(JsonParser.parseString(line).getAsJsonObject().get("tick").getAsInt()!=++tick)
                    throw new AssertionError("out of order ticks");
            }
        }
        if(tick!=75||parts<3)throw new AssertionError("lost debug segments "+parts+" ticks="+tick);
        System.out.println("BUILD_DEBUG_OK ordered multi-part export, metadata, redaction, write failure");
    }
}
