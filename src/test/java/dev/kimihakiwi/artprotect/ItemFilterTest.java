package dev.kimihakiwi.artprotect;

import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ItemFilterTest {
    @Test void filterRules(){ItemFilterChecks.run();}
    @Test void matchingPageAndActionExclusion()throws Exception{
        try(Connection c=DriverManager.getConnection("jdbc:sqlite::memory:")){
            Journal.createLocal(c);
            var a=record(1000,"drop_item","minecraft:diamond,4,YQ==\tname=Ruby");
            var b=record(2000,"drop_item","minecraft:diamond,4,YQ==\tname=Ruby");
            var wrong=record(3000,"drop_item","minecraft:diamond,4,YQ==\tname=Other");
            var chat=record(4000,"chat","minecraft:diamond,4,YQ==\tname=Ruby");
            Journal.insert(c,List.of(a,b,wrong,chat),false);
            var filter=new ItemFilter("diamond","Ruby",null,null,4,4);
            for(int page=0;page<2;page++){
                var q=new AuditQuery(null,"node",null,null,null,null,0,null,null,null,0,1,page,null,null,filter);
                assertEquals(List.of(page==0?b:a),Journal.query(c,q));
            }
        }
    }
    private static AuditRecord record(long time,String action,String detail){return new AuditRecord(UUID.randomUUID().toString(),time,"node","","world",0,64,0,"alice","Alice",action,"DIAMOND","","",detail,false);}
}
