package dev.kimihakiwi.artprotect;

import java.lang.reflect.Method;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

final class VaultMonitor {
    private final ArtProtect plugin;
    private final ArtProtectAPI api;
    private final BalanceSampler sampler=new BalanceSampler();
    private final int batch;
    private Class<?> economy;
    private Method balance,hasAccount,enabled,name;
    private Object previousProvider;
    private int cursor;
    private long warnAt;
    VaultMonitor(ArtProtect plugin,ArtProtectAPI api,int batch){this.plugin=plugin;this.api=api;this.batch=batch;}
    void start(int ticks){
        Plugin vault=Bukkit.getPluginManager().getPlugin("Vault");
        if(vault==null||!vault.isEnabled())return;
        try{
            economy=Class.forName("net.milkbowl.vault.economy.Economy",false,vault.getClass().getClassLoader());
            balance=economy.getMethod("getBalance",OfflinePlayer.class);
            hasAccount=economy.getMethod("hasAccount",OfflinePlayer.class);
            enabled=economy.getMethod("isEnabled");name=economy.getMethod("getName");
            Bukkit.getScheduler().runTaskTimer(plugin,this::poll,ticks,ticks);
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);}
    }
    void forget(UUID id){sampler.forget(id);}
    private void poll(){
        if(!plugin.enabled("economy")||Bukkit.getPluginManager().isPluginEnabled("ExcellentEconomy")){reset();return;}
        try{
            Object provider=Bukkit.getServicesManager().load(economy);
            if(provider==null||!Boolean.TRUE.equals(enabled.invoke(provider))){reset();return;}
            if(provider!=previousProvider){reset();previousProvider=provider;}
            String currency="vault:"+String.valueOf(name.invoke(provider));
            if(currency.length()>255)throw new IllegalArgumentException("Provider name too long");
            List<Player> players=new ArrayList<>(Bukkit.getOnlinePlayers());
            players.sort(Comparator.comparing(Player::getUniqueId));
            Set<UUID> online=new HashSet<>();for(Player p:players)online.add(p.getUniqueId());sampler.retain(online);
            if(players.isEmpty()){cursor=0;return;}
            long deadline=System.nanoTime()+3_000_000L;
            for(int i=0;i<Math.min(batch,players.size());i++){
                if(i>0&&System.nanoTime()>=deadline)break;
                Player p=players.get(Math.floorMod(cursor++,players.size()));
                UUID id=p.getUniqueId();
                try{
                    if(!Boolean.TRUE.equals(hasAccount.invoke(provider,p))){sampler.forget(id);continue;}
                    BalanceSampler.Change change=sampler.sample(id,((Number)balance.invoke(provider,p)).doubleValue());
                    if(change!=null&&!api.recordEconomy(id,p.getName(),currency,change.before(),change.after(),"Vault sampled net balance; cause unknown"))sampler.forget(id);
                }catch(ReflectiveOperationException|RuntimeException|LinkageError e){sampler.forget(id);warn(e);}
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){reset();warn(e);}
    }
    private void reset(){previousProvider=null;sampler.clear();cursor=0;}
    private void warn(Throwable e){long now=System.currentTimeMillis();if(now>=warnAt){warnAt=now+60_000;plugin.getLogger().warning("Vault balance observation unavailable: "+e.getClass().getSimpleName());}}
}
