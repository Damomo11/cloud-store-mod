package dev.cloudflight.building;

import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Atomic page and frontier updates. Each column has independent color and glass bits. */
final class MapArtProgress {
    private static final int PAGE_BITS=8192;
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
        if(!Files.exists(file))return;
        try(var db=open();var s=db.createStatement()){
            try(var r=s.executeQuery("SELECT identity,cursor FROM map_state WHERE id=1")){
                if(!r.next()||!identity.equals(r.getString(1)))throw new SQLException("地图画进度与工程或变换不一致");
                cursor=savedCursor=r.getInt(2);if(cursor<0||cursor>columns)throw new SQLException("地图画游标无效");
            }
            try(var r=s.executeQuery("SELECT page,confirmed,retained FROM map_pages")){
                while(r.next()){
                    int page=r.getInt(1);if(page<0 || page>(limit-1)/PAGE_BITS)throw new SQLException("地图画进度页无效");
                    restore(confirmed,r.getBytes(2),page);restore(retained,r.getBytes(3),page);
                }
            }
        }
        if(confirmed.intersects(retained))throw new SQLException("地图画确认与遗留记录冲突");
        count=confirmed.cardinality();exceptions=retained.cardinality();
    }
    private Connection open()throws SQLException{return DriverManager.getConnection("jdbc:sqlite:"+file);}
    private void restore(BitSet dest,byte[] data,int page)throws SQLException{
        if(data.length>PAGE_BITS/8)throw new SQLException("地图画进度页过长");
        var bits=BitSet.valueOf(data);int start=page*PAGE_BITS;
        if(start+bits.length()>limit)throw new SQLException("地图画进度超出源范围");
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
    private void write(int frontier,List<Page> pages)throws Exception{
        Files.createDirectories(file.getParent());
        try(var db=open()){
            db.setAutoCommit(false);
            try(var s=db.createStatement()){
                s.execute("CREATE TABLE IF NOT EXISTS map_state(id INTEGER PRIMARY KEY,identity TEXT NOT NULL,cursor INTEGER NOT NULL)");
                s.execute("CREATE TABLE IF NOT EXISTS map_pages(page INTEGER PRIMARY KEY,confirmed BLOB NOT NULL,retained BLOB NOT NULL)");
            }
            try(var p=db.prepareStatement("INSERT INTO map_state VALUES(1,?,?) ON CONFLICT(id) DO UPDATE SET cursor=excluded.cursor WHERE identity=excluded.identity")){
                p.setString(1,identity);p.setInt(2,frontier);if(p.executeUpdate()!=1)throw new SQLException("地图画工程身份已变化");
            }
            try(var p=db.prepareStatement("INSERT OR REPLACE INTO map_pages VALUES(?,?,?)")){
                for(var page:pages){
                    p.setInt(1,page.number);p.setBytes(2,page.confirmed);p.setBytes(3,page.retained);p.addBatch();
                }
                p.executeBatch();
            }
            db.commit();
        }
    }
}
