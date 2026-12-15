package dev.kimihakiwi.artprotect;

import java.math.BigDecimal;
import java.util.*;

final class BalanceSampler {
    record Change(String before,String after){}
    private final Map<UUID,BigDecimal> values=new HashMap<>();
    void clear(){values.clear();}
    void retain(Set<UUID> players){values.keySet().retainAll(players);}
    void forget(UUID player){values.remove(player);}
    Change sample(UUID player,double balance){
        if(!Double.isFinite(balance)){forget(player);return null;}
        BigDecimal current=BigDecimal.valueOf(balance).stripTrailingZeros();
        BigDecimal previous=values.put(player,current);
        return previous==null||previous.compareTo(current)==0?null:new Change(previous.toPlainString(),current.toPlainString());
    }
}
