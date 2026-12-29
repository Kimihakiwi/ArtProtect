package dev.kimihakiwi.artprotect;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.plugin.java.JavaPlugin;

final class Messages {
    private final Map<String,String> defaults,english,selected;
    private final java.util.logging.Logger logger;
    private final Set<String> warned=java.util.concurrent.ConcurrentHashMap.newKeySet();
    Messages(JavaPlugin plugin,String language){
        logger=plugin.getLogger();
        defaults=builtin(plugin,"en");
        if(defaults.isEmpty())plugin.getLogger().warning("Built-in English messages missing.");
        english=load(plugin,"en",defaults);
        String lang=language==null?"en":language.toLowerCase(Locale.ROOT);
        if(!Set.of("en","ko").contains(lang)){plugin.getLogger().warning("Unsupported language; using English.");lang="en";}
        Map<String,String> korean=load(plugin,"ko",builtin(plugin,"ko"));
        selected=lang.equals("ko")?korean:english;
    }
    private static Map<String,String> builtin(JavaPlugin plugin,String lang){
        try(InputStream in=plugin.getResource("messages_"+lang+".yml")){
            if(in==null)throw new IOException("Missing resource");
            YamlConfiguration y=new YamlConfiguration();y.load(new InputStreamReader(in,StandardCharsets.UTF_8));return strings(y);
        }catch(Exception e){plugin.getLogger().warning("Cannot load bundled messages "+lang);return Map.of();}
    }
    private static Map<String,String> load(JavaPlugin plugin,String lang,Map<String,String> builtIn){
        String name="messages_"+lang+".yml";Path file=plugin.getDataFolder().toPath().resolve(name);
        try{
            if(!Files.exists(file))plugin.saveResource(name,false);
            else try{ConfigUpgrade.merge(file,plugin.getResource(name));}
            catch(Exception e){plugin.getLogger().warning("Message merge skipped; original retained: "+name);}
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            Map<String,String> result=new HashMap<>(builtIn);result.putAll(strings(y));return Map.copyOf(result);
        }catch(Exception e){plugin.getLogger().warning("Cannot read "+name+"; using bundled messages.");return builtIn;}
    }
    private static Map<String,String> strings(YamlConfiguration y){
        Map<String,String> result=new HashMap<>();
        for(String key:y.getKeys(true))if(y.get(key) instanceof String s)result.put(key,s);
        return Map.copyOf(result);
    }
    private String template(String key){
        String base=defaults.get(key);if(base==null){warn(key);return fallback(key); }
        String candidate=selected.get(key);
        if(!MessageTemplate.valid(candidate,base)){warn(key);candidate=english.get(key);}
        if(!MessageTemplate.valid(candidate,base))candidate=base;
        return candidate;
    }
    String get(String key,Object... args){return MessageTemplate.render(template(key),args);}
    Component component(String key,Object... args){
        String template=template(key);
        // Help contains literal angle-bracket arguments; preserve the existing usage notation.
        if(key.equals("help"))return Component.text(MessageTemplate.render(template,args));
        try{
            var resolver=TagResolver.builder();
            for(int index:MessageTemplate.slots(template))resolver.resolver(Placeholder.unparsed("ap_arg_"+index,index<args.length?String.valueOf(args[index]):"?"));
            return MiniMessage.miniMessage().deserialize(MessageTemplate.tags(template),resolver.build());
        }catch(RuntimeException e){warn(key);return Component.text(MessageTemplate.render(defaults.getOrDefault(key,fallback(key)),args));}
    }
    private void warn(String key){if(warned.add(key))logger.warning("Missing or invalid message template: "+key);}
    static String fallback(String key,Object... args){return "ArtProtect: message unavailable. Check configuration and server log.";}
}
