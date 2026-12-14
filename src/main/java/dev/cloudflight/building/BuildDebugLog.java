package dev.cloudflight.building;

import com.google.gson.Gson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

/** Local only. All compression and disk access run on the ordered journal writer. */
final class BuildDebugLog {
    private final Path directory;
    private final long limit;
    private final ExecutorService writer;
    private final Gson gson=new Gson();
    private final AtomicInteger queued=new AtomicInteger();
    private final ByteArrayOutputStream pending=new ByteArrayOutputStream();
    private int skipped,lines,part;
    private long bytes;
    private Path file;
    private volatile String error="";

    BuildDebugLog(Path directory,ExecutorService writer,long limit){
        this.directory=directory;this.writer=writer;this.limit=limit;
    }
    String error(){return error;}
    void submit(Map<String,Object> frame){
        if(!error.isEmpty())return;
        if(queued.get()>=80){skipped++;return;}
        if(skipped>0){frame.put("droppedTicks",skipped);skipped=0;}
        queued.incrementAndGet();
        writer.execute(()->{
            try{if(error.isEmpty())write(frame);}
            catch(Exception e){error="调试日志写入失败 · "+e.getClass().getSimpleName();}
            finally{queued.decrementAndGet();}
        });
    }
    private void write(Map<String,Object> frame)throws IOException{
        if(lines%200==0 && Files.getFileStore(directory).getUsableSpace()<(1L<<30)){
            flush();error="可用空间不足 1 GiB";return;
        }
        byte[] data=(gson.toJson(frame)+"\n").getBytes(StandardCharsets.UTF_8);
        if(file==null || bytes+data.length>limit){
            flush();if(!error.isEmpty())return;
            file=directory.resolve(String.format(Locale.ROOT,"debug-%06d.jsonl.gz",++part));
            Files.createFile(file);bytes=0;
        }
        pending.write(data);bytes+=data.length;
        if(++lines%20==0)flush();
    }
    // Each batch is a complete gzip member, including while a long build is still running.
    void flush(){
        if(pending.size()==0 || !error.isEmpty())return;
        try{
            var compressed=new ByteArrayOutputStream();
            try(var gzip=new GZIPOutputStream(compressed)){pending.writeTo(gzip);}
            Files.write(file,compressed.toByteArray(),StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
            pending.reset();
        }catch(Exception e){error="调试日志写入失败 · "+e.getClass().getSimpleName();}
    }
}
