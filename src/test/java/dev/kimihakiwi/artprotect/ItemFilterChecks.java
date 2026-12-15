package dev.kimihakiwi.artprotect;

import java.util.*;

final class ItemFilterChecks {
    private static int checks;
    private static void check(boolean value){if(!value)throw new AssertionError("check "+checks);checks++;}
    private static void reject(Runnable r){try{r.run();throw new AssertionError("invalid filter accepted");}catch(IllegalArgumentException expected){checks++;}}
    private static AuditRecord record(String action,String detail){return new AuditRecord(UUID.randomUUID().toString(),1000,"node","","world",0,64,0,"alice","Alice",action,"STONE","","",detail,false);}
    static void run(){
        checks=0;
        var sword="minecraft:diamond_sword,1,YQ==\tname=<gold>왕의 Sword\tlore=희귀 100%_!\tenchant=minecraft:sharpness:5";
        var ingot="minecraft:gold_ingot,32,Yg==\tname=Royal\tlore=trade\tenchant=minecraft:unbreaking:1";
        var data=record("container_change","---before---\nsize=27\n0="+sword+"\n1="+ingot);
        check(new ItemFilter("DIAMOND_SWORD","왕의 sword","100%_!","sharpness",1,1).matches(data));
        check(!new ItemFilter("gold_ingot","왕의 sword",null,null,null,null).matches(data));
        check(!new ItemFilter(null,"Royal",null,"sharpness",null,null).matches(data));
        check(!new ItemFilter(null,null,"trade","sharpness",null,null).matches(data));
        check(!new ItemFilter("diamond_sword",null,null,null,2,64).matches(data));
        check(new ItemFilter("gold_ingot",null,null,null,16,64).matches(data));
        check(!new ItemFilter(null,null,null,"sharp",null,null).matches(data));
        check(!new ItemFilter(null,"YQ==",null,null,null,null).matches(data));
        check(!new ItemFilter(null,"sharpness",null,null,null,null).matches(data));
        check(!new ItemFilter(null,null,null,null,1,1).matches(record("chat",sword)));
        check(!new ItemFilter(null,null,null,null,1,1).matches(record("external:test",sword)));
        check(new ItemFilter("enchanted_book",null,null,"sharpness",null,null).matches(record("pickup_item","minecraft:enchanted_book,1,YQ==\tstored_enchant=minecraft:sharpness:4\nremaining=0")));
        check(new ItemFilter("diamond_sword",null,null,null,1,1).matches(record("transfer_attempt","requested="+sword)));
        check(new ItemFilter("diamond_sword",null,null,null,1,1).matches(record("transfer_observed","item="+sword)));
        check(Arrays.equals(ItemFilter.arguments(new String[]{"name:\"왕의","Sword\"","qty:1"}),new String[]{"name:왕의 Sword","qty:1"}));
        reject(()->ItemFilter.arguments(new String[]{"name:\"unclosed"}));
        reject(()->new ItemFilter(null,null,null,null,null,null));
        reject(()->new ItemFilter("bad key",null,null,null,null,null));
        reject(()->new ItemFilter(null,null,null,null,9,1));
        reject(()->new ItemFilter(null,"a\nb",null,null,null,null));
        var old=new AuditQuery(null,"node",null,null,null,null,0,null,null,null,0,10,0,null,null);check(old.itemFilter()==null);
        var ids=new ArrayList<String>();ids.add("record");var preview=new RepairPreview("token",UUID.randomUUID(),1000,ids,0,false);ids.clear();check(preview.recordIds().equals(List.of("record")));
        try{preview.recordIds().clear();throw new AssertionError("mutable preview");}catch(UnsupportedOperationException expected){checks++;}
    }
    public static void main(String[] args){run();System.out.println(checks+" item filter and preview model checks passed");}
}
