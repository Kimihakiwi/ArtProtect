package dev.kimihakiwi.artprotect;
import java.util.*;
import java.util.regex.*;
final class MessageTemplate {
    private static final Pattern SLOT=Pattern.compile("\\{([0-9]{1,2})}");
    private MessageTemplate(){}
    static Set<Integer> slots(String template){
        Set<Integer> result=new HashSet<>();Matcher m=SLOT.matcher(template);
        while(m.find())result.add(Integer.parseInt(m.group(1)));return result;
    }
    static boolean valid(String candidate,String reference){
        return candidate!=null&&!candidate.isBlank()&&candidate.length()<=8192&&slots(candidate).equals(slots(reference));
    }
    static String tags(String template){
        return SLOT.matcher(template).replaceAll("<ap_arg_$1>");
    }
    static String render(String template,Object... args){
        Matcher matcher=SLOT.matcher(template);StringBuilder out=new StringBuilder();
        while(matcher.find()){
            int idx=Integer.parseInt(matcher.group(1));
            matcher.appendReplacement(out,Matcher.quoteReplacement(idx<args.length?String.valueOf(args[idx]):"?"));
        }
        return matcher.appendTail(out).toString();
    }
}
