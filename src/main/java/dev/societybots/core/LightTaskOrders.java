package dev.societybots.core;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.StringReader;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** One explicit speech event, one optional model attempt. Replies never grant authority or invent a site. */
public final class LightTaskOrders {
    private LightTaskOrders() {}
    public enum Task {
        CHOP, GATHER, FOLLOW, RALLY, FARM, HAUL, STOP;
        public String id() { return name().toLowerCase(Locale.ROOT); }
    }
    /** Server-thread task identity; stopping/replacing work invalidates every older async proposal. */
    public static final class State {
        private Task active;
        private long revision;
        public Task active() { return active; }
        public long revision() { return revision; }
        public long beginUtterance() { return ++revision; }
        public void assign(Task task) { active=Objects.requireNonNull(task); ++revision; }
        public void cancel() { active=null; ++revision; }
    }
    public static List<String> ids() { return Arrays.stream(Task.values()).map(Task::id).toList(); }
    public static Optional<Task> rules(String raw) {
        String text=OrderLanguage.body(raw);
        if (text.isBlank() || text.length()>256 || text.matches(".*(?:[?？\"'“”‘’「」『』`/]|不|别|禁止|如果|假如|举例|复述|说过|怎么|为什么|是否|可以吗|能不能|没|吗|么).*") )
            return Optional.empty();
        // This package uses nearby natural resources and recorded work points, never a guessed named destination.
        if(text.matches(".*(?:[0-9]|仓库|矿区|林地|坐标|村庄|机器|钻石|铁矿|金矿|煤矿|铜矿|胡萝卜|土豆|甜菜|(?:东|西|南|北)(?:边|面|方|矿|农|林|仓)).*")) return Optional.empty();
        var found=EnumSet.noneOf(Task.class);
        if(text.matches(".*(?:停工|停止工作|停止干活|歇工|取消任务|停下).*") || text.matches("停止|停")) found.add(Task.STOP);
        if(text.matches(".*(?:砍|伐木).*") || text.matches(".*(?:采集|收集).*(?:木头|原木|树).*")) found.add(Task.CHOP);
        if(text.matches(".*(?:采集|收集|捡|拾取|摘浆果).*") ) found.add(Task.GATHER);
        if(found.contains(Task.CHOP)) found.remove(Task.GATHER);
        if(text.matches(".*(?:跟随|跟我|跟着我|随我).*") ) found.add(Task.FOLLOW);
        if(text.matches(".*(?:集合|过来|到我这里|到我这儿).*") ) found.add(Task.RALLY);
        if(found.contains(Task.FOLLOW)) found.remove(Task.RALLY);
        if(text.matches(".*(?:种田|种地|种小麦|种麦|收麦|收割|农活).*") ) found.add(Task.FARM);
        if(text.matches(".*(?:搬运|搬|运货|运东西).*") ) found.add(Task.HAUL);
        return found.size()==1?Optional.of(found.iterator().next()):Optional.empty();
    }
    /** Exact object, known lowercase task, unique keys, string fields and the selected live unit token. */
    public static Optional<Task> parse(String json,String target,String raw) {
        if(json==null || json.length()>512 || target==null) return Optional.empty();
        try(var reader=new JsonReader(new StringReader(json))) {
            reader.setLenient(false); reader.beginObject();
            var fields=new HashMap<String,String>();
            while(reader.hasNext()) {
                String key=reader.nextName();
                if(!Set.of("target","task").contains(key) || fields.containsKey(key) || reader.peek()!=JsonToken.STRING)
                    return Optional.empty();
                fields.put(key,reader.nextString());
            }
            reader.endObject();
            if(reader.peek()!=JsonToken.END_DOCUMENT || fields.size()!=2 || !target.equals(fields.get("target")))
                return Optional.empty();
            return rules(raw).filter(task->task.id().equals(fields.get("task")));
        } catch(Exception malformed) { return Optional.empty(); }
    }
    public static CompletableFuture<Optional<Task>> request(String raw,String target,boolean authorized,boolean enabled,
                                                            Supplier<CompletableFuture<String>> model) {
        var fallback=rules(raw);
        if(!authorized || fallback.isEmpty()) return CompletableFuture.completedFuture(Optional.empty());
        if(!enabled) return CompletableFuture.completedFuture(fallback);
        try {
            return model.get().handle((json,error)->error==null?parse(json,target,raw).or(()->fallback):fallback);
        } catch(RuntimeException unavailable) { return CompletableFuture.completedFuture(fallback); }
    }
}
