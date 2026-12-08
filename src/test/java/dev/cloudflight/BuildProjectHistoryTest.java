package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.BuildProjectHistory;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.zip.ZipFile;

public final class BuildProjectHistoryTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static JsonObject event(int second,String type,String extra){return JsonParser.parseString("{\"at\":\"2026-12-04T00:00:"+String.format("%02d",second)+"Z\",\"type\":\""+type+"\""+extra+"}").getAsJsonObject();}
    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("project-history");var a=root.resolve("a");var b=root.resolve("b");Files.createDirectories(a);Files.createDirectories(b);
        var events=List.of(event(0,"started",",\"clientVersion\":\"test\""),event(1,"phase",",\"phase\":\"scan\""),event(3,"blocks_confirmed",",\"positions\":[\"1,66,2\",\"1,67,2\"]"),event(4,"phase",",\"phase\":\"print\""),event(8,"paused",",\"phase\":\"paused\",\"reason\":\"test pause\""),event(18,"sample",",\"health\":16"));
        Files.writeString(a.resolve("events.jsonl"),String.join("\n",events.stream().map(JsonObject::toString).toList())+"\n");
        var next=List.of(event(40,"phase",",\"phase\":\"print\""),event(42,"blocks_confirmed",",\"positions\":[\"1,66,2\"]"),event(45,"completed",""));
        Files.writeString(b.resolve("events.jsonl"),String.join("\n",next.stream().map(JsonObject::toString).toList())+"\n");
        Class.forName("org.sqlite.JDBC");
        try(var c=DriverManager.getConnection("jdbc:sqlite:"+a.resolve("index.sqlite"));var s=c.createStatement()){
            s.execute("PRAGMA journal_mode=WAL");s.execute("CREATE TABLE events(sequence INTEGER PRIMARY KEY,at TEXT,type TEXT,data TEXT)");
            int index=0;for(var row:events)try(var p=c.prepareStatement("INSERT INTO events VALUES(?,?,?,?)")){p.setInt(1,++index);p.setString(2,row.get("at").getAsString());p.setString(3,row.get("type").getAsString());p.setString(4,row.toString());p.executeUpdate();}
            var stats=BuildProjectHistory.read(List.of(a,b));
            check(stats.get("activeMillis").getAsLong()==13000,"active time must exclude 10s pause and 22s between runs");
            check(stats.get("pausedMillis").getAsLong()==10000,"pause duration mismatch");
            check(stats.get("uniqueConfirmed").getAsInt()==2&&stats.get("confirmationEvents").getAsInt()==3,"repairs must not inflate unique positions");
            check(stats.get("minimumPlayerHealth").getAsInt()==16,"sample health not retained");
            check(stats.getAsJsonArray("warnings").isEmpty(),"WAL reader must work while writer remains open");
        }
        var damaged=BuildProjectHistory.read(List.of(a,root.resolve("missing")));check(damaged.getAsJsonArray("warnings").size()==1&&damaged.get("activeMillis").getAsLong()==8000,"missing old logs must leave visible partial statistics");
        Path projectEvents=root.resolve("project-events.jsonl");Files.writeString(projectEvents,event(50,"material_queue_stopped",",\"message\":\"pending\",\"cookie\":\"secret-cookie\"")+"\n");
        check(BuildProjectHistory.recent(List.of(a,b),projectEvents,2).getFirst().get("type").getAsString().equals("material_queue_stopped"),"project and run events must share chronological ordering");
        // A real historical run had a truncated JSONL tail while its transaction index was intact.
        Files.writeString(a.resolve("events.jsonl"),"{truncated\n",StandardOpenOption.APPEND);
        var metadata=JsonParser.parseString("{\"authorization\":\"secret-auth\",\"nested\":[{\"session_cookie\":\"secret-login\"}],\"projectId\":\"a\"}").getAsJsonObject();
        var exported=BuildProjectHistory.export(root.resolve("report.zip"),metadata,List.of(a,b),projectEvents);
        try(var zip=new ZipFile(exported.toFile())){for(var entry:Collections.list(zip.entries())){String text=new String(zip.getInputStream(entry).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);check(!text.contains("secret-"),"credentials leaked to exported report");}check(zip.getEntry("runs/1-a/events.jsonl")!=null&&zip.getEntry("runs/2-b/events.jsonl")!=null,"full per-run streams missing");check(zip.stream().noneMatch(e->e.getName().contains("sqlite")),"live SQLite/WAL must not be copied");String recovered=new String(zip.getInputStream(zip.getEntry("runs/1-a/events.jsonl")).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);check(recovered.lines().count()==events.size()&&!recovered.contains("truncated"),"transaction index must recover complete events from a truncated text log");}
        Files.writeString(projectEvents,"{broken\n");try{BuildProjectHistory.export(root.resolve("bad.zip"),metadata,List.of(a),projectEvents);throw new AssertionError("corrupt export reported success");}catch(JsonParseException expected){}
        check(!Files.exists(root.resolve("bad.zip")),"failed export left a partial archive");
        var measured=root.resolve("measured");Files.createDirectories(measured);
        Files.writeString(measured.resolve("events.jsonl"),event(0,"phase",",\"phase\":\"print\"")+"\n"+event(40,"usage_interval",",\"phase\":\"print\",\"activeMillis\":2000,\"unobservedMillis\":36000")+"\n"+event(45,"completed","")+"\n");
        var accurate=BuildProjectHistory.read(List.of(measured));check(accurate.get("activeMillis").getAsLong()==2000&&accurate.get("unobservedMillis").getAsLong()==36000,"local summary inflated a long unobserved gap instead of using measured intervals");
        var mapHistory=root.resolve("map");Files.createDirectories(mapHistory);
        var batch=event(1,"blocks_confirmed",",\"mapPositions\":{\"77\":[0,18878469],\"78\":[3]},\"count\":3");
        Files.writeString(mapHistory.resolve("events.jsonl"),batch+"\n"+batch+"\n");
        var mapStats=BuildProjectHistory.read(List.of(mapHistory));
        check(mapStats.get("uniqueConfirmed").getAsLong()==3&&mapStats.get("confirmationEvents").getAsLong()==6&&mapStats.getAsJsonObject("confirmedByLayer").get("77").getAsInt()==2,"map history lost independent bits or counted replays twice");
        check(dev.cloudflight.BuildCloudEvents.event(batch).getAsJsonObject("detail").get("count").getAsInt()==3,"map count lost from compact cloud facts");
        System.out.println("Passed project history timing, WAL reads, unique placement counts, partial warnings, event ordering and atomic redacted log export");
    }
}
