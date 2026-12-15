package dev.kimihakiwi.artprotect;

import java.util.*;
import java.util.regex.*;

final class ConfigMerge {
    private static final Pattern HEADER=Pattern.compile("^( *)([A-Za-z0-9_-]+):[ \\t]*(?:#.*)?$");
    private ConfigMerge(){}

    static String insert(String source,List<String> parent,String key,String fragment){
        String newline=source.contains("\r\n")?"\r\n":"\n";
        if(parent.isEmpty()){
            rejectDuplicate(source.split("\n",-1),0,0,key);
            return source+(source.isEmpty()||source.endsWith("\n")?"":newline)+fragment.replace("\n",newline);
        }
        String[] lines=source.split("\n",-1);
        List<String> path=new ArrayList<>();List<Integer> indents=new ArrayList<>();
        int offset=0;
        for(int i=0;i<lines.length;i++){
            String line=lines[i].endsWith("\r")?lines[i].substring(0,lines[i].length()-1):lines[i];
            if(!line.isBlank()&&!line.stripLeading().startsWith("#")){
                int indent=line.length()-line.stripLeading().length();
                while(!indents.isEmpty()&&indents.getLast()>=indent){indents.removeLast();path.removeLast();}
                Matcher m=HEADER.matcher(line);
                if(m.matches()){
                    path.add(m.group(2));indents.add(indent);
                    if(path.equals(parent)){
                        int childIndent=indent+2;
                        for(int j=i+1;j<lines.length;j++){
                            String child=lines[j].stripTrailing();
                            if(child.isBlank()||child.stripLeading().startsWith("#"))continue;
                            int width=child.length()-child.stripLeading().length();
                            if(width>indent)childIndent=width;
                            break;
                        }
                        rejectDuplicate(lines,i+1,childIndent,key);
                        StringBuilder addition=new StringBuilder();
                        for(String row:fragment.split("\n"))addition.append(" ".repeat(childIndent)).append(row).append(newline);
                        int end=offset+lines[i].length();
                        if(i==lines.length-1)return source+newline+addition;
                        return source.substring(0,end+1)+addition+source.substring(end+1);
                    }
                }
            }
            offset+=lines[i].length()+1;
        }
        throw new IllegalArgumentException("Unsupported YAML section: "+String.join(".",parent));
    }

    private static void rejectDuplicate(String[] lines,int start,int indent,String key){
        for(int i=start;i<lines.length;i++){
            String row=lines[i].stripTrailing();
            if(row.isBlank()||row.stripLeading().startsWith("#"))continue;
            int width=row.length()-row.stripLeading().length();
            if(width<indent)break;
            if(width==indent&&row.stripLeading().matches("(?:"+Pattern.quote(key)+"|'"+Pattern.quote(key)+"'|\""+Pattern.quote(key)+"\")[ \t]*:.*"))
                throw new IllegalStateException("Existing YAML key would be duplicated: "+key);
        }
    }
}
