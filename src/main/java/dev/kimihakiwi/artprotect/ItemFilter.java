package dev.kimihakiwi.artprotect;

import java.util.*;
import java.util.regex.*;

public record ItemFilter(String material,String name,String lore,String enchantment,Integer minAmount,Integer maxAmount) {
    static final class ScanLimit extends java.sql.SQLException {ScanLimit(){super("Item filter scan limit; narrow time, actor or action");}}
    static final List<String> ACTIONS=List.of("consume","drop_item","pickup_item","craft_attempt","smith_attempt","dispense_attempt","crafter_attempt","item_mend","shoot","inventory_snapshot","container_change","transfer_attempt","transfer_observed","shop_transaction","block_break","block_drop_evidence","player_death_evidence","entity_death_evidence","entity_death");
    private static final Pattern ITEM=Pattern.compile("(?:[0-9]{1,4}=|requested=|item=|main=|off=|record=)?([a-z0-9_.-]+:[a-z0-9_./-]+),([0-9]{1,10}),([A-Za-z0-9+/]+={0,2})(?:\\t(.*))?");
    public ItemFilter {
        material=key(material);enchantment=key(enchantment);
        name=search(name);lore=search(lore);
        if(minAmount!=null&&(minAmount<1||minAmount>1_000_000)||maxAmount!=null&&(maxAmount<1||maxAmount>1_000_000)||minAmount!=null&&maxAmount!=null&&minAmount>maxAmount)
            throw new IllegalArgumentException("Invalid item amount range");
        if(material==null&&name==null&&lore==null&&enchantment==null&&minAmount==null&&maxAmount==null)throw new IllegalArgumentException("Empty item filter");
    }
    private static String key(String value){
        if(value==null)return null;
        String result=value.toLowerCase(Locale.ROOT);
        if(!result.contains(":"))result="minecraft:"+result;
        if(result.length()>255||!result.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))throw new IllegalArgumentException("Invalid item or enchantment key");
        return result;
    }
    private static String search(String value){
        if(value==null)return null;
        if(value.isBlank()||value.length()>128||value.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid item text filter");
        return value.toLowerCase(Locale.ROOT);
    }
    private static boolean contains(String value,String needle){return value.toLowerCase(Locale.ROOT).contains(needle);}
    boolean matches(AuditRecord record){
        if(!ACTIONS.contains(record.action()))return false;
        for(String line:record.detail().split("\n")){
            Matcher matcher=ITEM.matcher(line);
            if(!matcher.matches())continue;
            if(material!=null&&!material.equals(matcher.group(1)))continue;
            long amount=Long.parseLong(matcher.group(2));
            if(amount<1||amount>Integer.MAX_VALUE||minAmount!=null&&amount<minAmount||maxAmount!=null&&amount>maxAmount)continue;
            boolean nameMatch=name==null,loreMatch=lore==null,enchantMatch=enchantment==null;
            String fields=matcher.group(4);
            if(fields!=null)for(String field:fields.split("\t")){
                if(name!=null&&field.startsWith("name=")&&contains(field.substring(5),name))nameMatch=true;
                if(lore!=null&&field.startsWith("lore=")&&contains(field.substring(5),lore))loreMatch=true;
                if(enchantment!=null&&(field.startsWith("enchant=")||field.startsWith("stored_enchant="))){
                    String value=field.substring(field.indexOf('=')+1);int colon=value.lastIndexOf(':');
                    if(colon>0&&value.substring(colon+1).matches("[0-9]{1,10}")&&value.substring(0,colon).equals(enchantment))enchantMatch=true;
                }
            }
            if(nameMatch&&loreMatch&&enchantMatch)return true;
        }
        return false;
    }
    static String[] arguments(String[] args){
        List<String> result=new ArrayList<>();
        for(int i=0;i<args.length;i++){
            String arg=args[i];int colon=arg.indexOf(':');
            if(colon<0||!Set.of("name","lore").contains(arg.substring(0,colon).toLowerCase(Locale.ROOT))||!arg.substring(colon+1).startsWith("\"")){result.add(arg);continue;}
            StringBuilder joined=new StringBuilder(arg.substring(0,colon+1));String part=arg.substring(colon+2);
            while(!part.endsWith("\"")){
                joined.append(part).append(' ');
                if(++i>=args.length||joined.length()>256)throw new IllegalArgumentException("Unclosed item filter quotation");
                part=args[i];
            }
            result.add(joined.append(part,0,part.length()-1).toString());
        }
        return result.toArray(String[]::new);
    }
}
