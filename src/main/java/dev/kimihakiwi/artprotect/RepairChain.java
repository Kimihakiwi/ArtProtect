package dev.kimihakiwi.artprotect;

import java.util.*;
import java.util.function.Function;

final class RepairChain {
    private RepairChain(){}
    static boolean simple(AuditRecord r){return r.repairable()&&Set.of("block_place","block_break").contains(r.action());}
    static AuditRecord collapse(AuditRecord head,Map<String,AuditRecord> selected,Function<String,String> predecessor){
        if(!simple(head))return head;
        AuditRecord tail=head;
        List<String> ids=new ArrayList<>();ids.add(head.id());
        Set<String> visited=new HashSet<>(ids);
        while(ids.size()<100){
            String previous=predecessor.apply(tail.id());
            AuditRecord r=previous==null?null:selected.get(previous);
            if(r==null||!simple(r)||!r.actorId().equals(head.actorId())||!r.node().equals(head.node())||!r.worldId().equals(head.worldId())||
                r.x()!=head.x()||r.y()!=head.y()||r.z()!=head.z()||!r.after().equals(tail.before())||!visited.add(r.id()))break;
            ids.add(r.id());tail=r;
        }
        if(ids.size()==1)return head;
        return new AuditRecord(head.id(),head.time(),head.node(),head.worldId(),head.worldName(),head.x(),head.y(),head.z(),head.actorId(),head.actor(),
            head.action(),head.target(),tail.before(),head.after(),"chain="+String.join(",",ids),true);
    }
}
