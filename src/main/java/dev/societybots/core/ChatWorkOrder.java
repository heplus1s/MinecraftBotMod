package dev.societybots.core;

import java.util.*;
import java.util.regex.Pattern;

/** Structured, player-addressed chat is an intake, not a grant of task or land authority. */
public final class ChatWorkOrder {
    private ChatWorkOrder() {}
    private static final String ADDRESS="[@＠]?[A-Za-z0-9_]{1,16}";
    private static final Pattern HEAD=Pattern.compile("^("+ADDRESS+"(?: +"+ADDRESS+"){0,7})[，,:：]\\s*(.+)$");
    private static final String MENTION="[@＠][A-Za-z0-9_]{1,16}";
    private static final Pattern SOLO=Pattern.compile("^("+ADDRESS+") +([^@＠].+)$");
    private static final Pattern SPOKEN_HEAD=Pattern.compile("^("+MENTION+"(?: +"+MENTION+"){0,7})\\s+([^@＠].+)$");
    private static final Pattern DIRECTIONAL_AREA=Pattern.compile("^(东北|东南|西南|西北|东|南|西|北)(?:方向|方)?$");
    private static final Pattern ACTION_REQUEST=Pattern.compile(
            "^(?:麻烦|请|帮我)?(?:你(?:们)?(?:去|到|在|把)?|去|到|在|把|给我|帮我)?\\s*"
            +"(?:(?!怎么|可以吗|为什么|有没有).){0,48}?(?:挖|采集|砍|运送|搬运|建造|放置|侦察|清理)"
            +"(?:(?!是什么|怎么|为什么).){1,48}$");
    private static final Pattern MINE=Pattern.compile("^(?:请)?(?:(?:去|到|在)\\s*([\\p{L}\\p{N}_-]{1,24}?)\\s*)?(?:给我)?挖钻石"
            +"(?:[，, ]*(?:挖到|共挖|目标)\\s*([1-9][0-9]{0,2})\\s*颗?(?:就停)?)?"
            +"(?:[，, ]*(?:放进|送到|交到)\\s*([\\p{L}\\p{N}_-]{1,24}))?[。！!]?$");
    private static final Pattern SCOUT=Pattern.compile("^(?:请)?侦察\\s*(?:(东北|东南|西南|西北|东|南|西|北)(?:方向)?(?:的)?)?(前哨站|敌对据点)[。！!]?$");
    private static final Pattern CLEAR=Pattern.compile("^(?:请)?清理\\s*(前哨站|敌对据点)(?:[：: ]+([\\p{L}\\p{N}_-]{1,24}))?[。！!]?$");
    private static final Pattern WOOD=Pattern.compile("^(?:请)?(?:去|到|在)?\\s*(东北|东南|西南|西北|东|南|西|北)(?:方向|方)?(?:的)?林地(?:内|里)?"
            +"[，, ]*(?:给我)?(?:采集木头|采集原木|砍木头|砍树)"
            +"(?:[，, ]*(?:采|砍|目标)\\s*([1-9][0-9]{0,2})\\s*根?(?:就停)?)?"
            +"(?:[，, ]*(?:放进|送到|交到)\\s*([\\p{L}\\p{N}_-]{1,24}))?[。！!]?$");
    private static final Pattern NAMED_WOOD=Pattern.compile("^(?:请)?(?:去|到|在)\\s*([\\p{L}\\p{N}_-]{1,24}?)\\s*(?:帮我|给我)?(?:采集木头|采集原木|砍木头|砍树)"
            +"(?:[，, ]*(?:采|砍|目标)\\s*([1-9][0-9]{0,2})\\s*根?(?:原木|木头)?(?:就停)?)?"
            +"(?:[，, ]*(?:放进|送到|交到)\\s*([\\p{L}\\p{N}_-]{1,24}))?[。！!]?$");
    public enum Kind { MINE_DIAMONDS, COLLECT_WOOD, SCOUT, CLEAR }
    public enum SiteKind { OUTPOST, HOSTILE_SITE }
    public enum Bearing { N, NE, E, SE, S, SW, W, NW }
    public record Draft(List<UUID> workers,Kind kind,String areaOrMarker,Integer quota,String warehouse,
                        SiteKind siteKind,Bearing bearing) {
        public Draft { workers=List.copyOf(workers); }
        public enum Missing { AREA, QUANTITY, WAREHOUSE, BEARING, MARKER }
        public Optional<Missing> missing() {
            return Optional.ofNullable(switch(kind) {
                case MINE_DIAMONDS,COLLECT_WOOD -> areaOrMarker==null?Missing.AREA:
                        quota==null?Missing.QUANTITY:warehouse==null?Missing.WAREHOUSE:null;
                case SCOUT -> bearing==null?Missing.BEARING:null;
                case CLEAR -> areaOrMarker==null?Missing.MARKER:null;
            });
        }
        public boolean needsMiningDetails() { return kind==Kind.MINE_DIAMONDS && missing().isPresent(); }

        /** Each reply only fills the currently asked field; it cannot replace a requested worker, job or previous answer. */
        public Optional<Draft> supplement(String input) {
            if(input==null || input.length()>48 || missing().isEmpty()) return Optional.empty();
            String value=input.strip();
            var field=missing().orElseThrow();
            return switch(field) {
                case AREA, MARKER -> validLabel(value)?Optional.of(new Draft(workers,kind,value,quota,warehouse,siteKind,bearing)):Optional.empty();
                case WAREHOUSE -> validLabel(value)?Optional.of(new Draft(workers,kind,areaOrMarker,quota,value,siteKind,bearing)):Optional.empty();
                case QUANTITY -> {
                    String number=value.replaceFirst("[颗根]$","").strip();
                    if(!number.matches("[1-9][0-9]{0,2}")) yield Optional.empty();
                    int count=Integer.parseInt(number);
                    yield count<=256?Optional.of(new Draft(workers,kind,areaOrMarker,count,warehouse,siteKind,bearing)):Optional.empty();
                }
                case BEARING -> {
                    var direction=direction(value.replaceFirst("方向$","").strip());
                    yield direction==null?Optional.empty():Optional.of(new Draft(workers,kind,areaOrMarker,quota,warehouse,siteKind,direction));
                }
            };
        }
    }
    private static boolean validLabel(String value) { return value.matches("[\\p{L}\\p{N}_-]{1,24}"); }
    private static Bearing direction(String value) {
        if(value==null) return null;
        return switch(value) {
            case "北" -> Bearing.N; case "东北" -> Bearing.NE; case "东" -> Bearing.E; case "东南" -> Bearing.SE;
            case "南" -> Bearing.S; case "西南" -> Bearing.SW; case "西" -> Bearing.W; case "西北" -> Bearing.NW;
            default -> null;
        };
    }

    /** Do not send an unresolved addressed work request into the ordinary conversational reply path. */
    public static boolean resemblesAction(String raw) {
        if(raw==null || raw.length()>256) return false;
        String input=raw.strip();
        var head=header(input);
        var body=head.matches()?head.group(2).strip():input;
        return ACTION_REQUEST.matcher(body).matches();
    }
    private static java.util.regex.Matcher header(String raw) {
        var punctuated=HEAD.matcher(raw);
        if(punctuated.matches()) return punctuated;
        var spoken=SPOKEN_HEAD.matcher(raw);
        return spoken.matches()?spoken:SOLO.matcher(raw);
    }

    /** Only an explicitly addressed, unambiguous subset of chat may create a draft. Model prose cannot post one. */
    public static Optional<Draft> parse(String raw,Map<String,UUID> online) {
        if(raw==null || raw.length()>256) return Optional.empty();
        var head=header(raw.strip());
        if(!head.matches()) return Optional.empty();
        var relevant=new HashMap<String,UUID>();
        online.forEach((name,id)->relevant.put(name.toLowerCase(Locale.ROOT),id));
        var workers=new LinkedHashSet<UUID>();
        for(var named:head.group(1).split(" +")) {
            var name=(named.startsWith("@") || named.startsWith("＠"))?named.substring(1):named;
            var id=relevant.get(name.toLowerCase(Locale.ROOT));
            if(id==null || !workers.add(id)) return Optional.empty();
        }
        String phrase=head.group(2).strip();
        var mining=MINE.matcher(phrase);
        if(mining.matches()) {
            var count=mining.group(2)==null?null:Integer.valueOf(mining.group(2));
            if(count!=null && count>256) return Optional.empty();
            String label=mining.group(1);
            var directionOnly=label==null?null:DIRECTIONAL_AREA.matcher(label);
            Bearing bearing=directionOnly!=null && directionOnly.matches()?direction(directionOnly.group(1)):null;
            return Optional.of(new Draft(List.copyOf(workers),Kind.MINE_DIAMONDS,bearing==null?label:null,
                    count,mining.group(3),null,bearing));
        }
        var wood=WOOD.matcher(phrase);
        if(wood.matches()) {
            Integer count=wood.group(2)==null?null:Integer.valueOf(wood.group(2));
            if(count!=null && count>256) return Optional.empty();
            return Optional.of(new Draft(List.copyOf(workers),Kind.COLLECT_WOOD,null,count,wood.group(3),null,direction(wood.group(1))));
        }
        var namedWood=NAMED_WOOD.matcher(phrase);
        if(namedWood.matches()) {
            Integer count=namedWood.group(2)==null?null:Integer.valueOf(namedWood.group(2));
            if(count!=null && count>256) return Optional.empty();
            return Optional.of(new Draft(List.copyOf(workers),Kind.COLLECT_WOOD,namedWood.group(1),count,namedWood.group(3),null,null));
        }
        if(workers.size()!=1) return Optional.empty(); // Military intake targets one responsible officer.
        var scout=SCOUT.matcher(phrase);
        if(scout.matches()) {
            return Optional.of(new Draft(List.copyOf(workers),Kind.SCOUT,null,null,null,site(scout.group(2)),direction(scout.group(1))));
        }
        var clear=CLEAR.matcher(phrase);
        if(clear.matches()) return Optional.of(new Draft(List.copyOf(workers),Kind.CLEAR,clear.group(2),null,null,site(clear.group(1)),null));
        return Optional.empty();
    }
    private static SiteKind site(String label) {
        return "前哨站".equals(label)?SiteKind.OUTPOST:SiteKind.HOSTILE_SITE;
    }
}
