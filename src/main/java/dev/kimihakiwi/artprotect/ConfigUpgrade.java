package dev.kimihakiwi.artprotect;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

final class ConfigUpgrade {
    private ConfigUpgrade(){}

    static int merge(Path file,InputStream resource)throws IOException,InvalidConfigurationException{
        String original=Files.readString(file,StandardCharsets.UTF_8),defaults;
        try(resource){defaults=new String(Objects.requireNonNull(resource).readAllBytes(),StandardCharsets.UTF_8);}
        YamlConfiguration existing=parse(original),template=parse(defaults);
        List<Addition> additions=new ArrayList<>();
        collect(existing,template,List.of(),additions);
        if(additions.isEmpty())return 0;
        if(original.lines().anyMatch(line->line.strip().equals("---")||line.strip().equals("...")))throw new IllegalArgumentException("Explicit YAML document markers require manual merge");
        String result=original;
        YamlConfiguration expected=parse(original);
        for(Addition a:additions){
            YamlConfiguration fragment=new YamlConfiguration();
            copy(fragment,a.key(),a.value());
            copyComments(fragment,a.key(),a.template(),a.key());
            String path=String.join(".",a.parent());
            copy(expected,path.isEmpty()?a.key():path+"."+a.key(),a.value());
            result=ConfigMerge.insert(result,a.parent(),a.key(),fragment.saveToString());
        }
        if(!flatten(expected).equals(flatten(parse(result))))throw new IllegalArgumentException("YAML merge would change existing values");
        if(!Files.readString(file,StandardCharsets.UTF_8).equals(original))throw new IOException("Configuration changed during merge");
        Path backup=file.resolveSibling(file.getFileName()+".backup-"+UUID.randomUUID());
        Path temp=Files.createTempFile(file.getParent(),".artprotect-config-",".tmp");
        try{
            Files.copy(file,backup,StandardCopyOption.COPY_ATTRIBUTES);
            Files.copy(file,temp,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.COPY_ATTRIBUTES);
            Files.writeString(temp,result,StandardCharsets.UTF_8,StandardOpenOption.TRUNCATE_EXISTING);
            try(var channel=java.nio.channels.FileChannel.open(temp,StandardOpenOption.WRITE)){channel.force(true);}
            if(!Files.readString(file,StandardCharsets.UTF_8).equals(original))throw new IOException("Configuration changed during merge");
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(temp);}
        return additions.size();
    }

    private record Addition(List<String> parent,String key,Object value,ConfigurationSection template){}
    private static YamlConfiguration parse(String text)throws InvalidConfigurationException{
        YamlConfiguration yaml=new YamlConfiguration();yaml.options().parseComments(true);yaml.loadFromString(text);return yaml;
    }
    private static void collect(ConfigurationSection current,ConfigurationSection defaults,List<String> parent,List<Addition> out){
        for(String key:defaults.getKeys(false)){
            Object value=defaults.get(key);
            if(!current.getKeys(false).contains(key)){out.add(new Addition(parent,key,value,defaults));continue;}
            Object previous=current.get(key);
            if(value instanceof ConfigurationSection section){
                if(!(previous instanceof ConfigurationSection child))throw new IllegalStateException("Expected YAML section: "+(parent.isEmpty()?key:String.join(".",parent)+"."+key));
                List<String> next=new ArrayList<>(parent);next.add(key);collect(child,section,List.copyOf(next),out);
            }
        }
    }
    private static void copy(ConfigurationSection dest,String key,Object value){
        if(value instanceof ConfigurationSection section){
            ConfigurationSection child=dest.createSection(key);
            for(String name:section.getKeys(false))copy(child,name,section.get(name));
        }else dest.set(key,value);
    }
    private static void copyComments(ConfigurationSection dest,String destKey,ConfigurationSection source,String sourceKey){
        dest.setComments(destKey,source.getComments(sourceKey));
        dest.setInlineComments(destKey,source.getInlineComments(sourceKey));
        if(source.get(sourceKey) instanceof ConfigurationSection section&&dest.get(destKey) instanceof ConfigurationSection target){
            for(String key:section.getKeys(false))copyComments(target,key,section,key);
        }
    }
    private static Map<String,Object> flatten(ConfigurationSection section){
        Map<String,Object> map=new LinkedHashMap<>();
        for(String key:section.getKeys(false)){
            Object v=section.get(key);map.put(key,v instanceof ConfigurationSection child?flatten(child):v);
        }
        return map;
    }
}
