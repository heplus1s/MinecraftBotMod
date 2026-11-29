package dev.societybots.core;

import java.util.*;
import java.util.regex.Pattern;

/** Short-lived conversational attention. It never grants job or payment permissions. */
public final class ChatAttention {
    public static final int MISSES=3;
    public static final long WINDOW=2400;
    private final Map<UUID,Focus> listening=new LinkedHashMap<>();
    private record Focus(int misses,long until) {}
    private static final Pattern CONTEXT=Pattern.compile(
            "^(那你|那你们|你刚才|你们刚才|你接着|你们接着|刚才那项|刚才的任务|上一条任务|上一项任务|这项任务|这个任务|进度怎么样|做到哪了|完成了吗|有结果了吗).{0,100}$");

    public static boolean looksRelated(String text) {
        return text!=null && (CONTEXT.matcher(text.strip()).matches() || asksWorkStatus(text));
    }

    private static final Pattern WORK_STATUS=Pattern.compile(
            "(做到哪[了儿]?|进度(怎么样|如何|呢)|做完了(吗|没)|完成了吗|还没动|需要什么材料|还缺什么|正在给我干活吗|刚才那活怎么样)");
    public static boolean asksWorkStatus(String text) {
        return text!=null && WORK_STATUS.matcher(text).find();
    }

    /** Only call for the same player's messages. Related is from the server's conversation evidence. */
    public Set<UUID> observe(Set<UUID> direct,Set<UUID> related,Set<UUID> online,long now) {
        listening.entrySet().removeIf(e->!online.contains(e.getKey()) || now>=e.getValue().until());
        var addressed=new LinkedHashSet<UUID>();
        if(!direct.isEmpty()) {
            direct.stream().filter(online::contains).limit(8).forEach(addressed::add);
        } else {
            related.stream().filter(listening::containsKey).forEach(addressed::add);
        }
        listening.replaceAll((id,f)->addressed.contains(id)?new Focus(0,now+WINDOW):new Focus(f.misses()+1,f.until()));
        listening.entrySet().removeIf(e->e.getValue().misses()>=MISSES);
        addressed.forEach(id->listening.put(id,new Focus(0,now+WINDOW)));
        return Set.copyOf(addressed);
    }

    /** Read before observe() so a typed response can be interpreted against a still-open thread. */
    public Set<UUID> active(Set<UUID> online,long now) {
        var result=new LinkedHashSet<UUID>();
        listening.forEach((id,focus)->{if(online.contains(id) && now<focus.until()) result.add(id);});
        return Set.copyOf(result);
    }
}
