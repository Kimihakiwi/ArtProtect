package dev.kimihakiwi.artprotect;

import org.junit.jupiter.api.Test;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class JournalTest {
    private AuditRecord event(String actor,String world,int x){
        return new AuditRecord(UUID.randomUUID().toString(),1000,"node","",world,x,64,0,actor,actor,
            "block_break","STONE","minecraft:stone","minecraft:air","",true);
    }
    @Test void idempotentInsertionAndFilters()throws Exception{
        try(Connection c=DriverManager.getConnection("jdbc:sqlite::memory:")){
            Journal.createLocal(c);
            AuditRecord a=event("Alice","world",0),b=event("Bob","world",15);
            Journal.insert(c,List.of(a,b),false);
            Journal.insert(c,List.of(a,b),false);
            AuditQuery all=new AuditQuery(null,"node",null,null,null,null,0,null,null,null,0,20,0);
            assertEquals(2,Journal.query(c,all).size());
            AuditQuery filter=new AuditQuery(null,"node","world","alice","block_break","stone",0,0,64,0,1,20,0);
            assertEquals(List.of(a),Journal.query(c,filter));
            AuditQuery injection=new AuditQuery(null,null,null,"' OR 1=1 --",null,null,0,null,null,null,0,20,0);
            assertTrue(Journal.query(c,injection).isEmpty());
        }
    }
    @Test void bounds(){
        assertThrows(IllegalArgumentException.class,()->new AuditQuery(null,null,null,null,null,null,0,null,null,null,0,201,0));
        assertThrows(IllegalArgumentException.class,()->new AuditQuery(null,null,null,null,null,null,0,1,null,null,0,10,0));
        assertThrows(IllegalArgumentException.class,()->new AuditQuery(null,null,null,null,null,null,0,null,null,null,257,10,0));
    }
}
