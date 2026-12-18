package dev.cloudflight.building;

import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** One sequence shared by history, export, and the acknowledged cloud cursor. */
public final class JournalEvents implements AutoCloseable {
    private static final int MAX_COUNT=128, MAX_BYTES=64<<20;
    private final JournalBlocks store;
    private final ArrayList<Event> pending=new ArrayList<>();
    private long buffered;
    public record Event(long sequence,String at,String type,String data){}
    @FunctionalInterface public interface Visitor {boolean visit(Event event)throws Exception;}

    JournalEvents(Path directory)throws IOException {
        store=new JournalBlocks(directory,JournalBlocks.EVENTS,true);
    }

    void append(long sequence,String at,String type,String data)throws IOException {
        if(data.length()>MAX_BYTES)throw new IOException("单条施工事件过大");
        if(buffered+data.length()>262144)flush();
        pending.add(new Event(sequence,at,type,data));
        buffered+=data.length();
        if(pending.size()>=MAX_COUNT||buffered>=262144||switch(type){
            case "sample","checkpoint","paused","completed" -> true;
            default -> false;
        })flush();
    }

    void flush()throws IOException {
        if(pending.isEmpty())return;
        store.append(pending.getFirst().sequence(),pending.size(),out->{
            for(var e:pending){
                out.writeUTF(e.at());out.writeUTF(e.type());
                byte[] data=e.data().getBytes(StandardCharsets.UTF_8);
                if(data.length>MAX_BYTES)throw new IOException("单条施工事件过大");
                out.writeInt(data.length);out.write(data);
            }
        });
        pending.clear();buffered=0;
    }

    @Override public void close()throws IOException {store.close();}

    public static boolean present(Path dir){
        return Files.isRegularFile(dir.resolve("events.idx")) || Files.isRegularFile(dir.resolve("events.tsl"))
            || Files.isRegularFile(dir.resolve("index.sqlite")) || Files.isRegularFile(dir.resolve("events.jsonl"));
    }

    public static void read(Path dir,long after,Visitor visitor)throws Exception {
        if(Files.exists(dir.resolve("events.idx"))||Files.exists(dir.resolve("events.tsl"))){
            try(var log=new JournalBlocks(dir,JournalBlocks.EVENTS,false)){
                long lo=0,hi=log.size();
                while(lo<hi){
                    long mid=(lo+hi)>>>1;
                    var b=log.block(mid);
                    if(b.key()+b.count()-1<=after)lo=mid+1;else hi=mid;
                }
                long next=after+1;
                for(long pos=lo;pos<log.size();pos++){
                    var b=log.block(pos);
                    if(b.count()>MAX_COUNT||b.key()>next||b.key()+b.count()<=next||pos!=lo&&b.key()!=next)
                        throw new IOException("施工事件序号不连续");
                    // A partial cloud batch must still verify the whole compressed block.
                    var batch=new ArrayList<Event>(b.count());
                    log.read(b,in->{
                        for(int i=0;i<b.count();i++){
                            String at=in.readUTF(),type=in.readUTF();
                            int length=in.readInt();
                            if(length<=0||length>MAX_BYTES||length>b.raw())throw new IOException("施工事件长度无效");
                            byte[] bytes=in.readNBytes(length);
                            if(bytes.length!=length)throw new EOFException("施工事件正文不完整");
                            batch.add(new Event(b.key()+i,at,type,new String(bytes,StandardCharsets.UTF_8)));
                        }
                    });
                    for(Event e:batch)if(e.sequence()>after&&!visitor.visit(e))return;
                    next=b.key()+b.count();
                }
            }
            return;
        }
        Path sqlite=dir.resolve("index.sqlite");
        if(Files.isRegularFile(sqlite)){
            try(var db=new LegacyJournal(sqlite)){
                db.scan("events",after,(seq,row)->visitor.visit(new Event(seq,(String)row[1],(String)row[2],(String)row[3])));
            }
            return;
        }
        try(var reader=Files.newBufferedReader(dir.resolve("events.jsonl"))){
            String line;long number=0;
            while((line=reader.readLine())!=null){
                if(line.isBlank())continue;
                var row=JsonParser.parseString(line).getAsJsonObject();
                number=row.has("sequence")?row.get("sequence").getAsLong():number+1;
                if(number>after&&!visitor.visit(new Event(number,row.get("at").getAsString(),row.get("type").getAsString(),line)))break;
            }
        }
    }
}
