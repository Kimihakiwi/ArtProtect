package dev.kimihakiwi.artprotect;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

final class RecoveryBatch {
    private static final int MAGIC=0x41505131;
    private static final long MAX_BYTES=134_217_728L;
    private RecoveryBatch(){}

    static Path save(Path directory,List<AuditRecord> records)throws IOException{
        return save(directory,records,"");
    }
    static Path save(Path directory,List<AuditRecord> records,String namespace)throws IOException{
        if(!namespace.matches("[a-z0-9-]{0,50}"))throw new IOException("Invalid recovery namespace");
        if(records.isEmpty()||records.size()>2048)throw new IOException("Invalid batch size");
        Files.createDirectories(directory);
        String ids=String.join(",",records.stream().map(AuditRecord::id).toList());
        String id=String.format(Locale.ROOT,"%019d-%s",records.getFirst().time(),UUID.nameUUIDFromBytes(ids.getBytes(StandardCharsets.UTF_8)))+namespace;
        Path temp=directory.resolve(id+"-"+UUID.randomUUID()+".tmp"),file=directory.resolve(id+".apq");
        if(Files.exists(file)){
            if(!load(file).equals(records))throw new IOException("Conflicting recovery batch");
            forceDirectory(directory);return file;
        }
        CRC32 crc=new CRC32();
        try{
            try(var raw=Files.newOutputStream(temp,StandardOpenOption.CREATE_NEW);var buffered=new BufferedOutputStream(raw)){
                var out=new DataOutputStream(new CheckedOutputStream(buffered,crc));
                out.writeInt(MAGIC);out.writeInt(records.size());
                for(AuditRecord r:records){
                    write(out,r.id());out.writeLong(r.time());write(out,r.node());write(out,r.worldId());write(out,r.worldName());
                    out.writeInt(r.x());out.writeInt(r.y());out.writeInt(r.z());write(out,r.actorId());write(out,r.actor());write(out,r.action());
                    write(out,r.target());write(out,r.before());write(out,r.after());write(out,r.detail());out.writeBoolean(r.repairable());
                }
                out.flush();new DataOutputStream(buffered).writeLong(crc.getValue());buffered.flush();
            }
            if(Files.size(temp)>MAX_BYTES)throw new IOException("Recovery batch exceeds size limit");
            try(FileChannel channel=FileChannel.open(temp,StandardOpenOption.WRITE)){channel.force(true);}
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE);
            forceDirectory(directory);
            return file;
        }catch(IOException e){
            try{Files.deleteIfExists(temp);}catch(IOException cleanup){e.addSuppressed(cleanup);}
            throw e;
        }
    }

    static List<Path> files(Path directory)throws IOException{
        if(!Files.exists(directory))return List.of();
        try(var stream=Files.list(directory)){
            List<Path> files=stream.filter(p->p.getFileName().toString().endsWith(".apq")).sorted().limit(8193).toList();
            if(files.size()>8192)throw new IOException("Recovery file limit exceeded");
            return files;
        }
    }

    static List<AuditRecord> load(Path file)throws IOException{
        if(Files.size(file)>MAX_BYTES)throw new IOException("Oversized recovery batch");
        CRC32 crc=new CRC32();
        try(var buffered=new BufferedInputStream(Files.newInputStream(file))){
            var in=new DataInputStream(new CheckedInputStream(buffered,crc));
            if(in.readInt()!=MAGIC)throw new IOException("Unknown recovery format");
            int count=in.readInt();if(count<1||count>2048)throw new IOException("Invalid recovery count");
            List<AuditRecord> records=new ArrayList<>(count);
            for(int i=0;i<count;i++)records.add(new AuditRecord(read(in,36),in.readLong(),read(in,64),read(in,36),read(in,128),
                in.readInt(),in.readInt(),in.readInt(),read(in,128),read(in,128),read(in,64),read(in,255),read(in,8192),read(in,8192),read(in,2_000_000),in.readBoolean()));
            long actual=crc.getValue(),expected=new DataInputStream(buffered).readLong();
            if(actual!=expected||buffered.read()!=-1)throw new IOException("Invalid recovery checksum or trailing data");
            return List.copyOf(records);
        }catch(IllegalArgumentException e){throw new IOException("Invalid recovery record",e);}
    }

    static void remove(Path file)throws IOException{Files.deleteIfExists(file);forceDirectory(file.getParent());}

    private static void forceDirectory(Path directory)throws IOException{
        try(FileChannel channel=FileChannel.open(directory,StandardOpenOption.READ)){channel.force(true);}
        catch(AccessDeniedException|UnsupportedOperationException e){if(!System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("win"))throw e;}
    }
    private static void write(DataOutputStream out,String value)throws IOException{
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);out.writeInt(bytes.length);out.write(bytes);
    }
    private static String read(DataInputStream in,int limit)throws IOException{
        int size=in.readInt();if(size<0||size>limit*4)throw new IOException("Invalid recovery string length");
        byte[] bytes=in.readNBytes(size);if(bytes.length!=size)throw new EOFException("Truncated recovery record");
        try{return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();}
        catch(java.nio.charset.CharacterCodingException e){throw new IOException("Invalid UTF-8 recovery data",e);}
    }
}
