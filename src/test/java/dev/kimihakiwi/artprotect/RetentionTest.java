package dev.kimihakiwi.artprotect;

import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RetentionTest {
    private AuditRecord record(String node,String action,String detail,long time){
        return new AuditRecord(UUID.randomUUID().toString(),time,node,"","world",1,64,3,"alice","Alice",action,"","","",detail,false);
    }
    @Test void protectsUnmirroredAndRepairRecords()throws Exception{
        try(Connection c=DriverManager.getConnection("jdbc:sqlite::memory:")){
            Journal.createLocal(c);
            AuditRecord mirrored=record("node","chat","",1000),pending=record("node","chat","",1000),other=record("other","chat","",1000),recent=record("node","chat","",3000),intent=record("node","repair_intent","",1000);
            Journal.insert(c,List.of(mirrored,pending,other,recent,intent),false);
            try(PreparedStatement s=c.prepareStatement("UPDATE artprotect_events SET mirrored=1 WHERE event_id=?")){s.setString(1,mirrored.id());s.executeUpdate();}
            assertEquals(1,Journal.purge(c,"node",2000,true,false));
            assertEquals(1,Journal.purge(c,"node",2000,true,true));
            assertEquals(0,Journal.purge(c,"node",2000,true,false));
            assertEquals(1,Journal.countUnresolved(c));
            Journal.insert(c,List.of(record("other","repair_sign","intent="+intent.id(),3000)),false);
            assertEquals(1,Journal.countUnresolved(c));
            Journal.insert(c,List.of(record("node","repair_sign","plan=abc\nintent="+intent.id()+"\nsource=xyz",3000)),false);
            assertEquals(0,Journal.countUnresolved(c));
        }
    }
    @Test void recognizesNewRepairOutcomes()throws Exception{
        try(Connection c=DriverManager.getConnection("jdbc:sqlite::memory:")){
            Journal.createLocal(c);
            for(String action:List.of("repair_regroup","repair_player_layout","repair_frame_rotation")){
                AuditRecord intent=record("node","repair_intent","",1000);
                Journal.insert(c,List.of(intent),false);
                assertEquals(1,Journal.countUnresolved(c));
                Journal.insert(c,List.of(record("node",action,"intent="+intent.id(),3000)),false);
                assertEquals(0,Journal.countUnresolved(c));
            }
        }
    }
}
