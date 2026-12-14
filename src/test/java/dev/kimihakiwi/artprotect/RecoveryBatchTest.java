package dev.kimihakiwi.artprotect;

import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RecoveryBatchTest {
    @TempDir Path directory;
    private AuditRecord record(String detail){
        return new AuditRecord(UUID.randomUUID().toString(),1000,"node","","world",1,64,3,"alice","Alice","chat","","","",detail,false);
    }
    @Test void roundTripAndRepeat()throws Exception{
        List<AuditRecord> records=List.of(record("한글\n\uD83D\uDE00"),record("line\t2"));
        Path saved=RecoveryBatch.save(directory,records);
        assertEquals(records,RecoveryBatch.load(saved));
        assertEquals(saved,RecoveryBatch.save(directory,records));
        assertEquals(List.of(saved),RecoveryBatch.files(directory));
        RecoveryBatch.remove(saved);
        assertTrue(RecoveryBatch.files(directory).isEmpty());
    }
    @Test void damagedDataFailsClosed()throws Exception{
        Path saved=RecoveryBatch.save(directory,List.of(record("data")));
        byte[] contents=Files.readAllBytes(saved);contents[contents.length-1]^=1;Files.write(saved,contents);
        assertThrows(IOException.class,()->RecoveryBatch.load(saved));
        assertTrue(Files.exists(saved));
        Files.write(saved,Arrays.copyOf(contents,12));
        assertThrows(IOException.class,()->RecoveryBatch.load(saved));
    }
    @Test void ignoresIncompleteTempFiles()throws Exception{
        Files.writeString(directory.resolve("unfinished.tmp"),"partial");
        assertTrue(RecoveryBatch.files(directory).isEmpty());
        assertTrue(Files.exists(directory.resolve("unfinished.tmp")));
    }
}
