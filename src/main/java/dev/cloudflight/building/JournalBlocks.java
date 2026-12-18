package dev.cloudflight.building;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.zip.*;

/**
 * Single-writer run files. Each committed block is one gzip member plus a fixed-size
 * checked index entry. The data reaches disk before the entry is published. Readers
 * pin an index length, so a concurrent append or an unfinished last entry is invisible.
 * A run is never reopened for writing after a restart.
 */
final class JournalBlocks implements AutoCloseable {
    static final int EVENTS=0x45565431, DEFERRED=0x44454631;
    private static final int WIDTH=40;
    private final int magic;
    private final FileChannel data,index;
    private long blocks;

    JournalBlocks(Path directory,int magic,boolean write)throws IOException {
        this.magic=magic;
        String name=magic==EVENTS?"events":"deferred";
        OpenOption[] mode=write ? new OpenOption[]{StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE}
            : new OpenOption[]{StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS};
        data=FileChannel.open(directory.resolve(name+".tsl"),mode);
        try {
            index=FileChannel.open(directory.resolve(name+".idx"),mode);
        } catch(IOException e){data.close();throw e;}
        blocks=index.size()/WIDTH;
    }

    @FunctionalInterface interface Output {void write(DataOutputStream out)throws IOException;}
    @FunctionalInterface interface Input {void read(DataInputStream in)throws Exception;}
    record Block(long key,int count,long offset,long bytes,int raw) {}
    long size(){return blocks;}

    private static final class FastGzip extends GZIPOutputStream {
        FastGzip(OutputStream out)throws IOException{super(out,32768);def.setLevel(Deflater.BEST_SPEED);}
    }

    void append(long key,int count,Output writer)throws IOException {
        if(key<1||count<1)throw new IOException("施工索引范围无效");
        long offset=data.position();
        int raw;
        var stream=new FilterOutputStream(Channels.newOutputStream(data)){
            @Override public void write(byte[] b,int off,int len)throws IOException{out.write(b,off,len);}
            @Override public void close()throws IOException{flush();}
        };
        try(var gzip=new FastGzip(stream);
            var out=new DataOutputStream(new BufferedOutputStream(gzip,32768))){
            writer.write(out);
            raw=out.size();
            if(raw==0||raw==Integer.MAX_VALUE)throw new IOException("施工数据块大小无效");
        }
        data.force(true);
        var bytes=ByteBuffer.allocate(WIDTH);
        bytes.putInt(magic).putInt(count).putLong(key).putLong(offset).putLong(data.position()-offset).putInt(raw);
        bytes.putInt(checksum(bytes)).flip();
        while(bytes.hasRemaining())index.write(bytes);
        index.force(true);
        blocks++;
    }

    private static int checksum(ByteBuffer bytes){
        var crc=new CRC32();crc.update(bytes.array(),0,WIDTH-4);return (int)crc.getValue();
    }

    Block block(long number)throws IOException {
        if(number<0||number>=blocks)throw new IOException("施工索引版本不完整");
        var b=ByteBuffer.allocate(WIDTH);
        index.position(number*WIDTH);
        while(b.hasRemaining())if(index.read(b)<0)throw new EOFException("施工索引截断");
        b.flip();
        int kind=b.getInt(),count=b.getInt();
        long key=b.getLong(),pos=b.getLong(),length=b.getLong();int raw=b.getInt();
        if(kind!=magic||count<=0||key<=0||pos<0||length<=0||pos>data.size()-length||raw<=0
                ||b.getInt()!=checksum(b))throw new IOException("施工索引校验失败");
        return new Block(key,count,pos,length,raw);
    }

    void read(Block b,Input reader)throws Exception {
        data.position(b.offset());
        var chunk=new FilterInputStream(Channels.newInputStream(data)){
            long left=b.bytes();
            @Override public int read(byte[] bytes,int off,int len)throws IOException{
                if(left==0)return -1;
                int n=super.read(bytes,off,(int)Math.min(left,len));
                if(n<0)throw new EOFException("施工数据块截断");
                left-=n;return n;
            }
            @Override public int read()throws IOException{
                if(left==0)return -1;
                int value=super.read();
                if(value<0)throw new EOFException("施工数据块截断");
                left--;return value;
            }
            @Override public int available()throws IOException{return (int)Math.min(left,super.available());}
            @Override public void close(){}
        };
        var gzip=new GZIPInputStream(chunk,32768){
            long expanded;
            @Override public int read(byte[] bytes,int off,int len)throws IOException{
                int n=super.read(bytes,off,len);
                if(n>0 && (expanded+=n)>b.raw())throw new IOException("施工数据块过长");
                return n;
            }
        };
        try(var in=new DataInputStream(new BufferedInputStream(gzip,32768))){
            reader.read(in);
            // Reading through EOF verifies gzip length and CRC, including for large revisions.
            if(in.read()!=-1||chunk.left!=0||gzip.expanded!=b.raw())throw new IOException("施工数据块尾部异常");
        }
    }

    static void atomic(Path target,byte[] bytes)throws IOException {
        var tmp=Files.createTempFile(target.getParent(),".tsl-", ".tmp");
        try {
            try(var channel=FileChannel.open(tmp,StandardOpenOption.WRITE)){
                var buffer=ByteBuffer.wrap(bytes);
                while(buffer.hasRemaining())channel.write(buffer);
                channel.force(true);
            }
            Files.move(tmp,target,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(tmp); }
    }

    @Override public void close()throws IOException{
        try{index.close();}finally{data.close();}
    }
}
