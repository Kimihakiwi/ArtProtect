package dev.kimihakiwi.artprotect;

import java.util.*;

final class ConfigObservationChecks {
    private static int checks;
    private static void check(boolean value){if(!value)throw new AssertionError("check "+checks);checks++;}
    static void run(){
        checks=0;
        String source="# 사용자 주석\r\nlogs: # keep\r\n    # old comment\r\n    blocks: false\r\nunknown: [1, 2]\r\n";
        String merged=ConfigMerge.insert(source,List.of("logs"),"teleport-suspicion","teleport-suspicion: false\n");
        check(merged.equals(source.replace("logs: # keep\r\n","logs: # keep\r\n    teleport-suspicion: false\r\n")));
        String nested="database:\n  mysql:\n    host: localhost\n  type: sqlite\n";
        check(ConfigMerge.insert(nested,List.of("database","mysql"),"port","port: 3306\n").equals(nested.replace("  mysql:\n","  mysql:\n    port: 3306\n")));
        check(ConfigMerge.insert("root: true",List.of(),"economy","economy:\n  enabled: false\n").equals("root: true\neconomy:\n  enabled: false\n"));
        try{ConfigMerge.insert("logs: {}\n",List.of("logs"),"blocks","blocks: true\n");throw new AssertionError("inline map");}catch(IllegalArgumentException expected){checks++;}
        try{ConfigMerge.insert("logs:\n  blocks: null\n",List.of("logs"),"blocks","blocks: true\n");throw new AssertionError("duplicate null");}catch(IllegalStateException expected){checks++;}
        try{ConfigMerge.insert("'economy': null\n",List.of(),"economy","economy: {}\n");throw new AssertionError("duplicate root");}catch(IllegalStateException expected){checks++;}
        UUID a=UUID.randomUUID(),b=UUID.randomUUID();BalanceSampler sample=new BalanceSampler();
        check(sample.sample(a,10)==null);check(sample.sample(a,10.0)==null);
        check(sample.sample(a,12.5).equals(new BalanceSampler.Change("10","12.5")));
        check(sample.sample(a,0).equals(new BalanceSampler.Change("12.5","0")));
        check(sample.sample(b,3)==null);sample.retain(Set.of(a));check(sample.sample(b,5)==null);
        check(sample.sample(a,Double.NaN)==null);check(sample.sample(a,100)==null);
        sample.clear();check(sample.sample(a,200)==null);
    }
    public static void main(String[] args){run();System.out.println(checks+" configuration and balance checks passed");}
}
