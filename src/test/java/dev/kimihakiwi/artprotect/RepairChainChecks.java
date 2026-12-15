package dev.kimihakiwi.artprotect;

import java.util.*;

final class RepairChainChecks {
    private static int checks;
    private static void check(boolean condition){if(!condition)throw new AssertionError("check "+checks);checks++;}
    private static AuditRecord record(String actor,int x,String before,String after){
        return new AuditRecord(UUID.randomUUID().toString(),1000,"node","00000000-0000-0000-0000-000000000001","world",x,64,0,actor,actor,
            "block_place","STONE",before,after,"",true);
    }
    static void run(){
        checks=0;
        var a=record("a",0,"air","stone");var b=record("a",0,"stone","dirt");var c=record("a",0,"dirt","cobblestone");
        var all=Map.of(a.id(),a,b.id(),b,c.id(),c);var links=Map.of(b.id(),a.id(),c.id(),b.id());
        var result=RepairChain.collapse(c,all,links::get);
        check(result.id().equals(c.id()));check(result.before().equals("air"));check(result.after().equals(c.after()));
        check(result.detail().equals("chain="+c.id()+","+b.id()+","+a.id()));
        check(RepairChain.collapse(c,Map.of(a.id(),a,c.id(),c),links::get).equals(c));
        for(var previous:List.of(record("b",0,"air","dirt"),record("a",1,"air","dirt"),record("a",0,"air","stone")))
            check(RepairChain.collapse(c,Map.of(previous.id(),previous),id->previous.id()).equals(c));
    }
    public static void main(String[] args){run();System.out.println(checks+" chain checks passed");}
}
