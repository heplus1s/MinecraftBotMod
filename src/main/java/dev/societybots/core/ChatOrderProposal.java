package dev.societybots.core;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.*;
import java.util.regex.Pattern;

/** Untrusted local extraction. Every field is grounded in this turn and the live name directory. */
public final class ChatOrderProposal {
    private ChatOrderProposal() {}
    private record Fields(String target,String intent,String site) {}
    private static Optional<Fields> read(String json) {
        if(json==null || json.length()>768) return Optional.empty();
        try(var reader=new JsonReader(new StringReader(json))) {
            reader.setLenient(false); reader.beginObject();
            var fields=new HashMap<String,String>();
            while(reader.hasNext()) {
                String key=reader.nextName();
                if(!Set.of("target","intent","site").contains(key) || fields.containsKey(key)
                        || reader.peek()!=JsonToken.STRING) return Optional.empty();
                fields.put(key,reader.nextString());
            }
            reader.endObject();
            if(reader.peek()!=JsonToken.END_DOCUMENT || fields.size()!=3) return Optional.empty();
            return Optional.of(new Fields(fields.get("target"),fields.get("intent"),fields.get("site")));
        } catch(IOException | IllegalArgumentException | IllegalStateException malformed) { return Optional.empty(); }
    }
    private static ChatWorkOrder.Kind intent(String body) {
        boolean mining=body.contains("钻石") && body.matches(".*(?:挖|采|弄|整).*");
        boolean iron=body.contains("铁矿") && body.matches(".*(?:挖|采|弄|整).*");
        boolean wood=body.matches(".*(?:木头|原木|树).*") && body.matches(".*(?:砍|采|弄|整).*");
        if((mining?1:0)+(iron?1:0)+(wood?1:0)!=1) return null;
        return mining?ChatWorkOrder.Kind.MINE_DIAMONDS:iron?ChatWorkOrder.Kind.MINE_IRON:ChatWorkOrder.Kind.COLLECT_WOOD;
    }
    public static boolean eligible(String raw,Map<String,UUID> names) {
        var address=Mentions.address(raw,names.keySet());
        return raw!=null && raw.length()<=256 && address.names().size()==1
                && !OrderLanguage.unsafeRequest(raw) && intent(address.body())!=null;
    }
    private static String location(String body) {
        if(body.matches(".*(?:从|在)(?:你|我)(?:的)?脚下.*")) return ChatWorkOrder.BOT_FEET;
        var match=Pattern.compile("(?:去|到|在|从)\\s*([\\p{L}\\p{N}_-]{1,24}?)\\s*(?:帮我|给我)?(?:挖|砍|采集|弄|整)").matcher(body);
        return match.find()?match.group(1):null;
    }
    private static Optional<ChatWorkOrder.Draft> grounded(String raw,Map<String,UUID> names,String target,ChatWorkOrder.Kind kind,String site) {
        if(!eligible(raw,names)) return Optional.empty();
        var address=Mentions.address(raw,names.keySet());
        if(!address.names().contains(target) || intent(address.body())!=kind) return Optional.empty();
        String body=address.body(), observed=location(body);
        if(site.isEmpty()) {
            if(observed!=null || LocalSiteHint.read(body)!=null) return Optional.empty();
        } else if(ChatWorkOrder.BOT_FEET.equals(site)) {
            if(!site.equals(observed)) return Optional.empty();
        } else if(!site.matches("[\\p{L}\\p{N}_-]{1,24}") || !body.contains(site)
                || !Pattern.compile("(?:去|到|在|从)\\s*"+Pattern.quote(site)).matcher(body).find()) return Optional.empty();
        Integer quota=null;
        var count=Pattern.compile("(?<![0-9])([1-9][0-9]{0,2})(?:颗|根|个|块)").matcher(body);
        if(count.find()) quota=Integer.valueOf(count.group(1));
        if(quota!=null && quota>256 || body.matches(".*[0-9].*") && quota==null) return Optional.empty();
        String depot=null;
        var storage=Pattern.compile("(?:放进|送到|交到)\\s*([\\p{L}\\p{N}_-]{1,24})$").matcher(body);
        if(storage.find()) depot=storage.group(1);
        return Optional.of(new ChatWorkOrder.Draft(List.of(names.get(target)),kind,site.isEmpty()?null:site,quota,depot,null,null,false));
    }
    public static Optional<ChatWorkOrder.Draft> accept(String raw,Map<String,UUID> names,String json) {
        return read(json).flatMap(fields->{
            try { return grounded(raw,names,fields.target(),ChatWorkOrder.Kind.valueOf(fields.intent()),fields.site()); }
            catch(IllegalArgumentException invalid) { return Optional.empty(); }
        });
    }
    public static Optional<ChatWorkOrder.Draft> fallback(String raw,Map<String,UUID> names) {
        if(!eligible(raw,names)) return Optional.empty();
        var address=Mentions.address(raw,names.keySet());
        String site=location(address.body());
        return grounded(raw,names,address.names().iterator().next(),intent(address.body()),site==null?"":site);
    }
    /** Invalid, unavailable and timed-out proposals all use the same deterministic fallback. */
    public static Optional<ChatWorkOrder.Draft> resolve(String raw,Map<String,UUID> names,String json) {
        return accept(raw,names,json).or(()->fallback(raw,names));
    }
}
