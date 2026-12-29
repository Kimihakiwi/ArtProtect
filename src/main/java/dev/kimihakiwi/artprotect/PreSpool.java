package dev.kimihakiwi.artprotect;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** One producer, one consumer: stage immutable batches before the database writer. */
final class PreSpool {
    record Batch(Path file,List<AuditRecord> records){}
    private final BlockingQueue<AuditRecord> pending;
    private final BlockingQueue<Batch> saved;
    private final List<AuditRecord> staging=new ArrayList<>();
    private final AtomicInteger files;
    private final AtomicInteger stagedCount=new AtomicInteger(),savedCount=new AtomicInteger();
    private final Path directory;
    private final int batchSize;
    private String stagingId;
    PreSpool(BlockingQueue<AuditRecord> pending,int capacity,int batchSize,Path directory,AtomicInteger files){
        this.pending=pending;this.saved=new ArrayBlockingQueue<>(capacity);this.batchSize=batchSize;this.directory=directory;this.files=files;
    }
    // Only the spool worker calls this; a failed batch stays staged for retry.
    boolean stage()throws IOException{
        if(saved.remainingCapacity()==0)return false;
        if(staging.isEmpty()){pending.drainTo(staging,batchSize);stagedCount.set(staging.size());stagingId="-spool-"+UUID.randomUUID();}
        if(staging.isEmpty())return false;
        Path file=RecoveryBatch.save(directory,staging,stagingId);
        files.incrementAndGet();
        List<AuditRecord> immutable=List.copyOf(staging);
        savedCount.addAndGet(immutable.size());
        saved.add(new Batch(file,immutable));
        staging.clear();stagedCount.set(0);
        return true;
    }
    Batch poll(){
        Batch b=saved.poll();if(b!=null)savedCount.addAndGet(-b.records().size());return b;
    }
    boolean hasSaved(){return !saved.isEmpty();}
    int waiting(){return stagedCount.get()+savedCount.get();}
    int staged(){return stagedCount.get();}
    // Call only when the producer is terminated. Never discard unsaved records.
    void takeStaging(List<AuditRecord> into){into.addAll(staging);staging.clear();stagedCount.set(0);}
}
