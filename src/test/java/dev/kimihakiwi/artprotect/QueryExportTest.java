package dev.kimihakiwi.artprotect;

import org.junit.jupiter.api.Test;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class QueryExportTest {
    @Test void exactSelectionAndLiteralEvidence()throws Exception{
        try(Connection c=DriverManager.getConnection("jdbc:sqlite::memory:")){
            Journal.createLocal(c);
            AuditRecord first=event(0,"prefix %_! suffix"),outside=event(4,"prefix %_! suffix"),different=event(0,"prefix %x! suffix");
            Journal.insert(c,List.of(first,outside,different),false);
            AuditQuery q=new AuditQuery(null,"node","world","alice","block_break","stone",0,null,null,null,0,20,0,"%_!",new AuditQuery.Bounds(-2,60,4,3,80,6));
            assertEquals(List.of(first),Journal.query(c,q));
        }
    }
    @Test void validatesBoundsAndPreservesOldConstructor(){
        assertThrows(IllegalArgumentException.class,()->new AuditQuery.Bounds(10,0,0,1,1,1));
        assertThrows(IllegalArgumentException.class,()->new AuditQuery.Bounds(0,0,0,513,1,1));
        AuditQuery old=new AuditQuery(null,"node",null,null,null,null,0,null,null,null,0,20,0);
        assertNull(old.evidence());assertNull(old.bounds());
    }
    @Test void jsonLineEscaping(){
        String line=AuditExport.json(event(0,"hello\n\"world\"\t\uD83D\uDE00"));
        assertFalse(line.contains("\n"));
        assertTrue(line.contains("hello\\n\\\"world\\\"\\t\\ud83d\\ude00"));
    }
    private AuditRecord event(int x,String detail){
        return new AuditRecord(UUID.randomUUID().toString(),1000,"node","","world",x,64,5,"Alice","Alice","block_break","STONE","minecraft:stone","minecraft:air",detail,true);
    }
}
