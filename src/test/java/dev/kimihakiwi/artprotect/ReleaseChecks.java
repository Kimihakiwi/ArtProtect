package dev.kimihakiwi.artprotect;

import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

final class ReleaseChecks {
    private static int checks;
    private static void check(boolean b){if(!b)throw new AssertionError("release check "+checks);checks++;}
    private static AuditRecord event(String action,String detail) {
        return new AuditRecord(UUID.randomUUID().toString(),1000,"node","","world",0,64,0,"alice","Alice",action,"STONE","","",detail,false);
    }
    static void run()throws Exception {
        checks=0;
        Path root=Files.createTempDirectory("ap-spool-");
        try{
            var pending=new ArrayBlockingQueue<AuditRecord>(8);
            var files=new AtomicInteger();
            var directory=root.resolve("recovery");
            var spool=new PreSpool(pending,1,2,directory,files);
            var a=event("block_break","a");var b=event("block_break","b");var c=event("block_break","c");
            pending.addAll(List.of(a,b,c));
            Files.writeString(directory,"blocked");
            try{spool.stage();throw new AssertionError("expected disk failure");}catch(IOException expected){checks++;}
            check(spool.staged()==2&&pending.size()==1&&files.get()==0);
            Files.delete(directory);
            check(spool.stage());
            check(spool.waiting()==2&&spool.hasSaved()&&files.get()==1);
            check(!spool.stage()&&pending.size()==1);
            var saved=spool.poll();
            check(saved.records().equals(List.of(a,b))&&spool.waiting()==0);
            check(RecoveryBatch.load(saved.file()).equals(List.of(a,b)));
            check(spool.stage());
            var next=spool.poll();
            check(next.records().equals(List.of(c))&&files.get()==2);
            check(RecoveryBatch.files(directory).size()==2);
            check(RecoveryBatch.load(next.file()).equals(List.of(c)));
            check(!spool.stage()&&spool.poll()==null);
            RecoveryBatch.remove(saved.file());RecoveryBatch.remove(next.file());
            check(RecoveryBatch.files(directory).isEmpty());
            Files.delete(directory);Files.writeString(directory,"blocked");
            pending.add(a);
            try{spool.stage();throw new AssertionError("expected disk failure");}catch(IOException expected){checks++;}
            var remaining=new ArrayList<AuditRecord>();spool.takeStaging(remaining);
            check(remaining.equals(List.of(a))&&spool.staged()==0);
        }finally{
            try(var paths=Files.walk(root)){for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
        }
        check(MessageTemplate.valid("한국어 {1} {0}","English {0} {1}"));
        check(!MessageTemplate.valid("invalid {2}","English {0}"));
        check(!MessageTemplate.valid("","English"));
        check(MessageTemplate.render("{0} {1}","{1}","$5\\test").equals("{1} $5\\test"));
        check(MessageTemplate.render("누락 {0}").equals("누락 ?"));
        check(MessageTemplate.tags("<red>{0}</red> {1}").equals("<red><ap_arg_0></red> <ap_arg_1>"));
        var component=net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(
            MessageTemplate.tags("<red>{0}</red>"),net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed("ap_arg_0","<blue>literal"));
        check(plain(component).equals("<blue>literal"));
        var item="minecraft:diamond_sword,1,YQ==\tname=Test";
        var filter=new ItemFilter("diamond_sword","test",null,null,1,1);
        check(filter.matches(event("block_drop_evidence","---drops---\n0="+item)));
        check(filter.matches(event("player_death_evidence","---inventory---\n0="+item)));
        check(filter.matches(event("entity_death_evidence","---entity---\nmain="+item)));
        check(filter.matches(event("block_break","record="+item)));
        check(!filter.matches(event("external:skript","0="+item)));
    }
    private static String plain(net.kyori.adventure.text.Component c){
        StringBuilder out=new StringBuilder(c instanceof net.kyori.adventure.text.TextComponent t?t.content():"");
        for(var child:c.children())out.append(plain(child));return out.toString();
    }
    public static void main(String[] args)throws Exception{run();System.out.println(checks+" release spool, messages and evidence checks passed");}
}
