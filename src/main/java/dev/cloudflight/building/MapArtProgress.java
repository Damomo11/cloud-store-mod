package dev.cloudflight.building;

import java.nio.file.*;
import java.io.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.zip.*;
import java.util.*;

/** Atomic page and frontier updates. Each column has independent color and glass bits. */
final class MapArtProgress {
    static final String FILE="map-progress.tsl";
    private static final int MAGIC=0x4d415031, PAGE_BITS=8192, MAX_COLUMNS=32_000_000;
    private final SortedMap<Integer,Page> savedPages=new TreeMap<>();
    private Stamp stamp;
    private record Stamp(Object key,long size,java.nio.file.attribute.FileTime modified) {}
    record Snapshot(String identity,int cursor,SortedMap<Integer,Page> pages) {}
    private final BitSet confirmed=new BitSet(),retained=new BitSet(),dirty=new BitSet();
    private final Path file;
    private final String identity;
    private final int limit;
    private final long[] pageVersions;
    private final Object writeLock=new Object();
    private long queued,committed;
    private long count,exceptions;
    int cursor;
    private int savedCursor;
    MapArtProgress(Path file,String identity,int columns)throws Exception{
        this.file=file;this.identity=identity;limit=Math.multiplyExact(columns,2);
        pageVersions=new long[(int)((limit+(long)PAGE_BITS-1)/PAGE_BITS)];
        stamp=stamp(file);
        if(!exists(file))return;
        var snapshot=read(file);
        if(!identity.equals(snapshot.identity()))throw new IOException("地图画进度与工程或变换不一致");
        cursor=savedCursor=snapshot.cursor();
        if(cursor<0||cursor>columns)throw new IOException("地图画游标无效");
        savedPages.putAll(snapshot.pages());
        for(var row:savedPages.values()){
            if(row.number()>=pageVersions.length)throw new IOException("地图画进度页无效");
            restore(confirmed,row.confirmed(),row.number());restore(retained,row.retained(),row.number());
        }
        if(confirmed.intersects(retained))throw new IOException("地图画确认与遗留记录冲突");
        count=confirmed.cardinality();exceptions=retained.cardinality();
    }
    private static Stamp stamp(Path file)throws IOException{
        if(Files.notExists(file,LinkOption.NOFOLLOW_LINKS))return null;
        var attrs=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attrs.isRegularFile())throw new IOException("地图画进度路径无效");
        return new Stamp(attrs.fileKey(),attrs.size(),attrs.lastModifiedTime());
    }
    static boolean exists(Path file){
        return Files.exists(file,LinkOption.NOFOLLOW_LINKS) ||
            FILE.equals(file.getFileName().toString()) && Files.exists(file.resolveSibling("map-progress.sqlite"));
    }
    private static void add(SortedMap<Integer,Page> pages,int number,byte[] confirmed,byte[] retained)throws IOException{
        if(number<0||number>(MAX_COLUMNS*2-1)/PAGE_BITS||confirmed.length>PAGE_BITS/8||retained.length>PAGE_BITS/8
            ||pages.put(number,new Page(number,0,confirmed,retained))!=null)throw new IOException("地图画进度页无效");
    }
    private static byte[] bits(DataInputStream in)throws IOException{
        int n=in.readUnsignedShort();if(n>PAGE_BITS/8)throw new IOException("地图画进度页过长");
        byte[] data=new byte[n];in.readFully(data);return data;
    }
    static Snapshot read(Path file)throws Exception{
        var pages=new TreeMap<Integer,Page>();
        if(Files.notExists(file,LinkOption.NOFOLLOW_LINKS)&&FILE.equals(file.getFileName().toString())){
            try(var db=new LegacyJournal(file.resolveSibling("map-progress.sqlite"))){
                Snapshot[] snapshot={null};
                db.scan("map_state",0,(id,row)->{
                    if(id==1)snapshot[0]=new Snapshot((String)row[1],Math.toIntExact((Long)row[2]),pages);
                    return false;
                });
                if(snapshot[0]==null)throw new IOException("旧地图画进度缺少工程信息");
                db.scan("map_pages",-1,(id,row)->{add(pages,Math.toIntExact(id),(byte[])row[1],(byte[])row[2]);return true;});
                return snapshot[0];
            }
        }
        try(var in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS))))){
            if(in.readInt()!=MAGIC)throw new IOException("未知地图画进度格式");
            var state=new Snapshot(in.readUTF(),in.readInt(),pages);
            int count=in.readInt();
            if(count<0||count>(MAX_COLUMNS*2-1)/PAGE_BITS+1)throw new IOException("地图画进度页数无效");
            for(int i=0;i<count;i++)add(pages,in.readInt(),bits(in),bits(in));
            if(in.read()!=-1)throw new IOException("地图画进度尾部异常");
            return state;
        }
    }
    private void restore(BitSet dest,byte[] data,int page)throws IOException{
        var bits=BitSet.valueOf(data);int start=page*PAGE_BITS;
        if(start+bits.length()>limit)throw new IOException("地图画进度超出源范围");
        bits.stream().forEach(i->dest.set(start+i));
    }
    long confirmed(){return count;}
    long retained(){return exceptions;}
    boolean known(int bit){return confirmed.get(bit);}
    boolean skipped(int bit){return retained.get(bit);}
    private void changed(int bit){int page=bit/PAGE_BITS;pageVersions[page]++;dirty.set(page);}
    synchronized void observe(int bit,boolean matches){
        if(confirmed.get(bit)!=matches){confirmed.set(bit,matches);count+=matches?1:-1;changed(bit);}
        if(matches && retained.get(bit)){retained.clear(bit);exceptions--;changed(bit);}
    }
    synchronized void retain(int bit){if(!confirmed.get(bit)&&!retained.get(bit)){retained.set(bit);exceptions++;changed(bit);}}
    synchronized void reopen(){
        for(int i=retained.nextSetBit(0);i>=0;i=retained.nextSetBit(i+1))changed(i);
        retained.clear();exceptions=0;cursor=0;
    }
    record Page(int number,long version,byte[] confirmed,byte[] retained){}
    @FunctionalInterface interface Write {void run()throws Exception;}
    synchronized Write pending(){
        if(dirty.isEmpty()&&cursor==savedCursor&&queued==committed)return null;
        var pages=new ArrayList<Page>();
        for(int i=dirty.nextSetBit(0);i>=0;i=dirty.nextSetBit(i+1)){
            int start=i*PAGE_BITS;pages.add(new Page(i,pageVersions[i],confirmed.get(start,start+PAGE_BITS).toByteArray(),retained.get(start,start+PAGE_BITS).toByteArray()));
        }
        int frontier=cursor;long revision=++queued;
        return ()->{
            synchronized(writeLock){
                if(revision<=committed)return;
                write(frontier,pages);
                synchronized(this){
                    for(var page:pages)if(pageVersions[page.number()]==page.version())dirty.clear(page.number());
                    savedCursor=frontier;committed=revision;
                }
            }
        };
    }
    void save()throws Exception{var task=pending();if(task!=null)task.run();}
    // Only dirty pages cross the game thread. Publish a complete compressed image
    // so a failed write can never advance the frontier without its matching pages.
    private void write(int frontier,List<Page> pages)throws IOException{
        if(frontier<0||frontier>limit/2)throw new IOException("地图画游标无效");
        Files.createDirectories(file.getParent());
        var next=new TreeMap<>(savedPages);
        for(var page:pages){
            if(page.confirmed().length==0 && page.retained().length==0)next.remove(page.number());
            else next.put(page.number(),page);
        }
        var buffer=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(buffer)))){
            out.writeInt(MAGIC);out.writeUTF(identity);out.writeInt(frontier);out.writeInt(next.size());
            for(var page:next.values()){
                out.writeInt(page.number());
                out.writeShort(page.confirmed().length);out.write(page.confirmed());
                out.writeShort(page.retained().length);out.write(page.retained());
            }
        }
        if(!Objects.equals(stamp,stamp(file)))throw new IOException("地图画进度已由其他任务修改，请重新加载");
        JournalBlocks.atomic(file,buffer.toByteArray());
        stamp=stamp(file);
        savedPages.clear();savedPages.putAll(next);
    }
}
