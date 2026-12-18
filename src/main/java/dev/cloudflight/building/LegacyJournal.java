package dev.cloudflight.building;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/**
 * Read only the UTF-8 rowid tables written by earlier TSL Hub versions. Never run
 * SQL, create a -shm file, load a driver, or change an existing game directory.
 * File and WAL layouts: https://sqlite.org/fileformat2.html
 */
final class LegacyJournal implements AutoCloseable {
    @FunctionalInterface interface Rows {boolean row(long rowid,Object[] values)throws Exception;}
    private record Stamp(Object id,long size,java.nio.file.attribute.FileTime modified){}
    private record Fileset(Stamp data,Stamp wal){}
    private record Frames(int pages,Map<Integer,Long> offsets){}
    private record Cached(Fileset stamp,Frames frames){}
    // Upload batches repeatedly open the same immutable logs. Reuse only the offsets,
    // never the row contents. Do not cache partially verified or changing files.
    private static final LinkedHashMap<Path,Cached> CACHE=new LinkedHashMap<>(16,.75f,true);
    private final Path file,walFile;
    private final FileChannel data;
    private FileChannel wal;
    private final int pageSize;
    private final Fileset original;
    private final Map<String,Integer> roots=new HashMap<>();
    private Frames frames;

    private static Stamp stamp(Path path)throws IOException{
        if(Files.notExists(path,LinkOption.NOFOLLOW_LINKS))return null;
        var a=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        require(a.isRegularFile());return new Stamp(a.fileKey(),a.size(),a.lastModifiedTime());
    }
    private Fileset snapshot()throws IOException{
        Path rollback=file.resolveSibling(file.getFileName()+"-journal");
        if(Files.exists(rollback)&&Files.size(rollback)>0)throw new IOException("旧工程存在未结束的回滚日志，请先用旧版完成恢复");
        return new Fileset(stamp(file),stamp(walFile));
    }

    LegacyJournal(Path file)throws Exception {
        this.file=file;walFile=file.resolveSibling(file.getFileName()+"-wal");
        original=snapshot();
        data=FileChannel.open(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);
        try{
            var header=read(data,0,100);
            require(header.getLong(0)==0x53514c6974652066L&&header.getLong(8)==0x6f726d6174203300L);
            int size=header.getShort(16)&0xffff;
            pageSize=size==1?65536:size;
            require(pageSize>=512&&Integer.bitCount(pageSize)==1&&header.get(20)==0&&data.size()%pageSize==0);
            frames=new Frames(Math.toIntExact(data.size()/pageSize),Map.of());
            if(original.wal()!=null&&original.wal().size()>0){
                wal=FileChannel.open(walFile,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);
                Cached cached;
                synchronized(CACHE){cached=CACHE.get(file);}
                if(cached!=null&&cached.stamp().equals(original))frames=cached.frames();
                else{
                    frames=committedFrames();
                    require(snapshot().equals(original));
                    if(frames.offsets().size()<=65536)synchronized(CACHE){
                        CACHE.put(file,new Cached(original,frames));
                        if(CACHE.size()>12)CACHE.pollFirstEntry();
                    }
                }
            }
            var first=page(1);
            require(first.getInt(56)==1&&first.getShort(16)==header.getShort(16));
            scanRoot(1,-1,(id,row)->{
                if(row.length==5&&"table".equals(row[0])&&row[1] instanceof String name&&row[3] instanceof Long root)
                    roots.put(name,Math.toIntExact(root));
                return true;
            });
        }catch(Exception e){close();throw e;}
    }
    private static void require(boolean ok)throws IOException {
        if(!ok)throw new IOException("旧施工数据库不完整、正在改写或格式不支持，原文件已保留");
    }
    private static ByteBuffer read(FileChannel ch,long pos,int length)throws IOException{
        var buf=ByteBuffer.allocate(length);
        while(buf.hasRemaining())if(ch.read(buf,pos+buf.position())<0)throw new EOFException("旧日志已截断");
        return buf.flip();
    }
    private static final class Sum {
        final ByteOrder order;
        int a,b;
        Sum(int magic)throws IOException{
            require(magic==0x377f0682||magic==0x377f0683);
            order=magic==0x377f0682?ByteOrder.LITTLE_ENDIAN:ByteOrder.BIG_ENDIAN;
        }
        void update(ByteBuffer bytes,int start,int end){
            bytes.order(order);
            for(int i=start;i<end;i+=8){a+=bytes.getInt(i)+b;b+=bytes.getInt(i+4)+a;}
            bytes.order(ByteOrder.BIG_ENDIAN);
        }
        boolean matches(ByteBuffer buf,int i){return a==buf.getInt(i)&&b==buf.getInt(i+4);}
    }
    private Frames committedFrames()throws IOException{
        var head=read(wal,0,32);
        var checksum=new Sum(head.getInt(0));
        checksum.update(head,0,24);
        require(checksum.matches(head,24)&&head.getInt(4)==3007000&&head.getInt(8)==pageSize);
        var committed=new HashMap<Integer,Long>();var pending=new HashMap<Integer,Long>();
        int pages=frames.pages();
        int stride=pageSize+24;
        long length=wal.size();
        for(long pos=32;pos+stride<=length;pos+=stride){
            var frame=read(wal,pos,stride);
            if(frame.getLong(8)!=head.getLong(16))break; // Recycled WAL tail from a previous salt.
            checksum.update(frame,0,8);checksum.update(frame,24,stride);
            require(checksum.matches(frame,16));
            int page=frame.getInt(0),end=frame.getInt(4);
            require(page>0&&end>=0);
            pending.put(page,pos+24);
            if(end!=0){
                pages=end;
                committed.putAll(pending);pending.clear();
            }
        }
        return new Frames(pages,committed);
    }
    private ByteBuffer page(int number)throws IOException{
        require(number>0&&number<=frames.pages());
        Long offset=frames.offsets().get(number);
        return offset==null?read(data,(number-1L)*pageSize,pageSize):read(wal,offset,pageSize);
    }
    private static long variable(ByteBuffer b){
        long v=0;
        for(int i=0;i<8;i++){
            int next=b.get()&255;
            v=(v<<7)|(next&127);
            if(next<128)return v;
        }
        return (v<<8)|(b.get()&255);
    }

    /** Table leaves store a prefix locally and spill large events onto overflow pages. */
    private ByteBuffer payload(ByteBuffer cell,int size)throws IOException{
        require(size>0&&size<=64*1024*1024);
        if(size<=pageSize-35)return cell.slice(cell.position(),size);
        int min=(pageSize-12)*32/255-23;
        int local=min+(size-min)%(pageSize-4);
        if(local>pageSize-35)local=min;
        var bytes=new byte[size];
        cell.get(bytes,0,local);
        int more=cell.getInt();
        while(local<size){
            var p=page(more);more=p.getInt();
            int count=Math.min(size-local,pageSize-4);
            p.get(bytes,local,count);local+=count;
        }
        require(more==0);
        return ByteBuffer.wrap(bytes);
    }
    private static Object[] fields(ByteBuffer record)throws IOException{
        int end=Math.toIntExact(variable(record));
        require(end>=record.position()&&end<=record.limit()&&end<=256);
        var body=record.duplicate().position(end);
        Object[] values=new Object[8];int count=0;
        while(record.position()<end){
            require(count<values.length);
            int type=Math.toIntExact(variable(record));
            if(type==8||type==9)values[count]=(long)type-8;
            else if(type>=1&&type<=6){
                int len=type<=4?type:type==5?6:8;
                long n=body.get();
                for(int i=1;i<len;i++)n=(n<<8)|(body.get()&255);
                values[count]=n;
            }else if(type>=12){
                int n=(type-12)/2;
                require(n<=body.remaining());
                if((type&1)!=0){
                    values[count]=new String(body.array(),body.arrayOffset()+body.position(),n,StandardCharsets.UTF_8);
                    body.position(body.position()+n);
                }else{
                    byte[] blob=new byte[n];body.get(blob);values[count]=blob;
                }
            }else require(type==0);
            count++;
        }
        require(record.position()==end&&!body.hasRemaining());
        return Arrays.copyOf(values,count);
    }

    boolean hasTable(String name){return roots.containsKey(name);}
    void scan(String table,long after,Rows rows)throws Exception{
        Integer root=roots.get(table);
        if(root==null)throw new IOException("旧施工索引缺少表 "+table);
        scanRoot(root,after,rows);
    }
    private void scanRoot(int root,long after,Rows rows)throws Exception {
        try{walk(root,after,rows,new HashSet<>(),0);}
        catch(BufferUnderflowException|IndexOutOfBoundsException|ArithmeticException|ClassCastException e){
            throw new IOException("旧施工表格式异常，原文件已保留",e);
        }
    }
    private boolean walk(int number,long after,Rows rows,Set<Integer> seen,int depth)throws Exception{
        require(depth<=32&&seen.add(number));
        var b=page(number);
        int p=number==1?100:0;
        int type=b.get(p);require(type==5||type==13);
        int count=b.getShort(p+3)&65535;
        int pointers=p+(type==5?12:8);
        require(pointers+2*count<=pageSize);
        for(int i=0;i<count;i++){
            int start=b.getShort(pointers+2*i)&65535;
            require(start>=pointers+2*count);
            b.position(start);
            if(type==5){
                int child=b.getInt();
                if(variable(b)>after&&!walk(child,after,rows,seen,depth+1))return false;
            }else{
                int len=Math.toIntExact(variable(b));
                long id=variable(b);
                if(id>after&&!rows.row(id,fields(payload(b,len))))return false;
            }
        }
        return type!=5||walk(b.getInt(p+8),after,rows,seen,depth+1);
    }
    @Override public void close()throws IOException{
        try{if(wal!=null)wal.close();}finally{data.close();}
        require(snapshot().equals(original));
    }
}
