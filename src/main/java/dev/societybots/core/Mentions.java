package dev.societybots.core;

import java.util.*;
import java.util.regex.*;

/** Resolve only observed live Bot names, including Chinese names adjacent to an order. */
public final class Mentions {
    private Mentions() {}
    public record Address(Set<String> names,String body) {
        public Address { names=Collections.unmodifiableSet(new LinkedHashSet<>(names)); }
    }
    public static Address address(String message,Set<String> onlineNames) {
        if(message==null || message.length()>512) return new Address(Set.of(),"");
        String text=OrderLanguage.normalize(message);
        boolean order=text.matches(".*(?:挖|采|砍|木头|原木|钻石|脚下|矿区|林地|改去|改到|换到|改成|改为|工作|加工|种|钓鱼|搬运|剪羊毛|喂养|繁殖|清理|侦察|从|坐标).*");
        var names=new LinkedHashSet<String>();
        var sorted=new ArrayList<>(onlineNames);
        sorted.sort(Comparator.comparingInt(String::length).reversed().thenComparing(String::compareTo));
        for(String name:sorted) {
            if(name.isBlank()) continue;
            String normalized=OrderLanguage.normalize(name);
            boolean latin=normalized.matches("[A-Za-z0-9_]+");
            String edges=latin?"(?<![A-Za-z0-9_@])@?" : "(?<!@)@?";
            var matcher=Pattern.compile(edges+Pattern.quote(normalized)+(latin?"(?![A-Za-z0-9_])":""),Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(text);
            var out=new StringBuffer();
            while(matcher.find()) {
                boolean explicit=matcher.group().startsWith("@");
                boolean leading=text.substring(0,matcher.start()).isBlank();
                if(explicit || leading || order) {
                    names.add(name); matcher.appendReplacement(out," ");
                }
            }
            matcher.appendTail(out); text=out.toString();
        }
        return new Address(names,OrderLanguage.body(text));
    }
    public static Set<String> namedBots(String message, Set<String> onlineNames) {
        return address(message,onlineNames).names();
    }
}
