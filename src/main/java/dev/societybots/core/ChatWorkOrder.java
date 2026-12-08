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
    private static final Pattern MINE=Pattern.compile("^(?:请)?(?:(?:去|到|在)\\s*([\\p{L}\\p{N}_-]{1,24}?)\\s*)?(?:给我)?挖(钻石|铁矿)"
            +"(?:[，, ]*(?:挖到|共挖|目标)\\s*([1-9][0-9]{0,2})\\s*颗?(?:就停)?)?"
            +"(?:[，, ]*(?:放进|送到|交到)\\s*([\\p{L}\\p{N}_-]{1,24}))?[。！!]?$");
    private static final Pattern SCOUT=Pattern.compile("^(?:请)?侦察\\s*(?:(东北|东南|西南|西北|东|南|西|北)(?:方向)?(?:的)?)?(前哨站|敌对据点)[。！!]?$");
    private static final Pattern CLEAR=Pattern.compile("^(?:请)?(?:去)?清理\\s*(前哨站|敌对据点)(?:[：: ]*([\\p{L}\\p{N}_-]{1,24}))?[。！!]?$");
    private static final Pattern WOOD=Pattern.compile("^(?:请)?(?:去|到|在)?\\s*(东北|东南|西南|西北|东|南|西|北)(?:方向|方)?(?:的)?林地(?:内|里)?"
            +"[，, ]*(?:给我)?(?:采集木头|采集原木|砍木头|砍树)"
            +"(?:[，, ]*(?:采|砍|目标)\\s*([1-9][0-9]{0,2})\\s*根?(?:就停)?)?"
            +"(?:[，, ]*(?:放进|送到|交到)\\s*([\\p{L}\\p{N}_-]{1,24}))?[。！!]?$");
    private static final Pattern NAMED_WOOD=Pattern.compile("^(?:请)?(?:去|到|在)\\s*([\\p{L}\\p{N}_-]{1,24}?)\\s*(?:帮我|给我)?(?:采集木头|采集原木|砍木头|砍树)"
            +"(?:[，, ]*(?:采|砍|目标)\\s*([1-9][0-9]{0,2})\\s*根?(?:原木|木头)?(?:就停)?)?"
            +"(?:[，, ]*(?:放进|送到|交到)\\s*([\\p{L}\\p{N}_-]{1,24}))?[。！!]?$");
    public static final int AS_MANY_CAP=256;
    public static final String BOT_FEET="@bot_feet";
    public enum Location { MISSING, LABEL, BOT_FEET }
    private static final Pattern UNDER_FOOT=Pattern.compile(
            "^(?:就)?(?:(?:从|在)(?:你|我)(?:的)?脚下|在这里)(?:开始)?(?:挖)?(?:就可以|就行|即可|就好|可以)?$");
    public static boolean underFoot(String text) {
        return text!=null && UNDER_FOOT.matcher(text.strip().replaceFirst("[。！!，,；;]+$", "").strip()).matches();
    }
    public enum Kind { MINE_DIAMONDS, MINE_IRON, COLLECT_WOOD, SCOUT, CLEAR }
    public enum SiteKind { OUTPOST, HOSTILE_SITE }
    public enum Bearing { N, NE, E, SE, S, SW, W, NW }
    public record Draft(List<UUID> workers,Kind kind,String areaOrMarker,Integer quota,String warehouse,
                        SiteKind siteKind,Bearing bearing,boolean asManyAsPossible) {
        public Draft(List<UUID> workers,Kind kind,String areaOrMarker,Integer quota,String warehouse,SiteKind siteKind,Bearing bearing) {
            this(workers,kind,areaOrMarker,quota,warehouse,siteKind,bearing,false);
        }
        public Location location() { return areaOrMarker==null?Location.MISSING:BOT_FEET.equals(areaOrMarker)?Location.BOT_FEET:Location.LABEL; }
        public Draft { workers=List.copyOf(workers); }
        public enum Missing { AREA, QUANTITY, WAREHOUSE, BEARING, MARKER }
        public Optional<Missing> missing() {
            return Optional.ofNullable(switch(kind) {
                case MINE_DIAMONDS,MINE_IRON,COLLECT_WOOD -> areaOrMarker==null?Missing.AREA:
                        quota==null?Missing.QUANTITY:warehouse==null && !asManyAsPossible?Missing.WAREHOUSE:null;
                case SCOUT -> bearing==null?Missing.BEARING:null;
                case CLEAR -> areaOrMarker==null?Missing.MARKER:null;
            });
        }
        public boolean needsMiningDetails() { return kind==Kind.MINE_DIAMONDS && missing().isPresent(); }

        /** Field-only legacy clarification; revisions use revise() to replace location or intent explicitly. */
        public Optional<Draft> supplement(String input) {
            if(input==null || input.length()>48 || missing().isEmpty()) return Optional.empty();
            String value=input.strip();
            var field=missing().orElseThrow();
            return switch(field) {
                case AREA, MARKER -> field==Missing.AREA && underFoot(value)
                        ?Optional.of(new Draft(workers,kind,BOT_FEET,quota,warehouse,siteKind,bearing,asManyAsPossible))
                        :validLabel(value)?Optional.of(new Draft(workers,kind,value,quota,warehouse,siteKind,bearing,asManyAsPossible)):Optional.empty();
                case WAREHOUSE -> !underFoot(value) && validLabel(value)?Optional.of(new Draft(workers,kind,areaOrMarker,quota,value,siteKind,bearing,asManyAsPossible)):Optional.empty();
                case QUANTITY -> {
                    if(value.equals("尽可能多")) yield Optional.of(new Draft(workers,kind,areaOrMarker,AS_MANY_CAP,warehouse,siteKind,bearing,true));
                    String number=value.replaceFirst("[颗根]$","").strip();
                    if(!number.matches("[1-9][0-9]{0,2}")) yield Optional.empty();
                    int count=Integer.parseInt(number);
                    yield count<=256?Optional.of(new Draft(workers,kind,areaOrMarker,count,warehouse,siteKind,bearing,asManyAsPossible)):Optional.empty();
                }
                case BEARING -> {
                    var direction=direction(value.replaceFirst("方向$","").strip());
                    yield direction==null?Optional.empty():Optional.of(new Draft(workers,kind,areaOrMarker,quota,warehouse,siteKind,direction,asManyAsPossible));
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
        String input=OrderLanguage.body(raw);
        var head=header(input);
        var body=head.matches()?head.group(2).strip():input;
        return !OrderLanguage.unsafeRequest(input) && ACTION_REQUEST.matcher(body).matches();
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
        var address=Mentions.address(raw,online.keySet());
        if(address.names().isEmpty()) return Optional.empty();
        return parseBody(address.body(),address.names().stream().map(online::get).distinct().toList());
    }

    /** Also used to hold an unaddressed request until the player supplies a live Bot name. */
    public static Optional<Draft> parseBody(String raw,List<UUID> workers) {
        if(raw==null || raw.length()>256 || OrderLanguage.unsafeRequest(raw)) return Optional.empty();
        String phrase=OrderLanguage.body(raw).replaceAll("[,:;]+", " ").replaceFirst("^(?:改成|改为|换成)\\s*", "");
        phrase=phrase.replace("帮我", "").replace("给我", "").strip();
        phrase=phrase.replaceAll("挖(?:一点|点|些)(?:钻石)","挖钻石")
                .replaceAll("(?:砍|采集)(?:一点|点|些)(木头|原木|树)","砍$1");
        phrase=phrase.replaceFirst("^把周围的树砍了[.!]?$", "砍树");
        if(phrase.matches("^去(?:挖|砍|采集).*$")) phrase=phrase.substring(1);
        String feet=null;
        var feetPrefix=Pattern.compile("^(?:就)?(?:从|在)(?:你|我)(?:的)?脚下(?:开始)?(.*)$").matcher(phrase);
        if(feetPrefix.matches()) { feet=BOT_FEET; phrase=feetPrefix.group(1).strip(); }
        phrase=phrase.replaceFirst("[.!]+$", "");
        boolean asMany=phrase.contains("挖尽可能多的钻石");
        var mining=MINE.matcher(phrase.replace("挖尽可能多的钻石","挖钻石"));
        if(mining.matches()) {
            Integer count=mining.group(3)==null?(asMany?Integer.valueOf(AS_MANY_CAP):null):Integer.valueOf(mining.group(3));
            if(count!=null && count>256) return Optional.empty();
            String label=mining.group(1);
            var directionOnly=label==null?null:DIRECTIONAL_AREA.matcher(label);
            Bearing bearing=directionOnly!=null && directionOnly.matches()?direction(directionOnly.group(1)):null;
            return Optional.of(new Draft(List.copyOf(workers),"铁矿".equals(mining.group(2))?Kind.MINE_IRON:Kind.MINE_DIAMONDS,
                    feet!=null?feet:bearing==null?label:null,count,mining.group(4),null,bearing,asMany));
        }
        if(phrase.matches("(?:采集木头|采集原木|砍木头|砍原木|砍树)[.!]?"))
            return Optional.of(new Draft(workers,Kind.COLLECT_WOOD,feet,null,null,null,null));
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
    public static boolean gathering(Draft draft) {
        return draft.kind()==Kind.MINE_DIAMONDS || draft.kind()==Kind.MINE_IRON || draft.kind()==Kind.COLLECT_WOOD;
    }
    /** Optional quota/depot defaults allow a bounded real job to start in one turn. */
    public static Draft readyToStart(Draft draft) {
        if(!gathering(draft)) return draft;
        return new Draft(draft.workers(),draft.kind(),draft.areaOrMarker()==null?BOT_FEET:draft.areaOrMarker(),
                draft.quota()==null?AS_MANY_CAP:draft.quota(),draft.warehouse(),draft.siteKind(),draft.bearing(),
                draft.asManyAsPossible() || draft.warehouse()==null);
    }
    public static Draft forWorkers(Draft draft,List<UUID> workers) {
        return new Draft(workers,draft.kind(),draft.areaOrMarker(),draft.quota(),draft.warehouse(),draft.siteKind(),draft.bearing(),draft.asManyAsPossible());
    }
    /** A location correction takes precedence over the currently requested optional field. */
    public static Optional<Draft> revise(Draft prior,String input) {
        if(input==null || OrderLanguage.unsafeRequest(input)) return Optional.empty();
        String value=OrderLanguage.body(input);
        var replacement=parseBody(value,prior.workers());
        if(replacement.isPresent()) return replacement;
        if(gathering(prior)) {
            String location=underFoot(value)?BOT_FEET:null;
            var place=Pattern.compile("^(?:改去|改到|换到|改在|去|到|在|从)\\s*([\\p{L}\\p{N}_-]{1,24}?)(?:开始)?(?:挖|采集|砍树)?$").matcher(value);
            if(location==null && place.matches() && !value.contains("脚下")) location=place.group(1);
            if(location==null && value.matches("[\\p{L}\\p{N}_-]{1,20}(?:矿区|林地|工区)")) location=value;
            if(location!=null) return Optional.of(new Draft(prior.workers(),prior.kind(),location,prior.quota(),prior.warehouse(),prior.siteKind(),null,prior.asManyAsPossible()));
        }
        return prior.supplement(value);
    }
    /** Prefer a usable existing home; never create a home or guess a third location. */
    public static <T> Optional<T> defaultStart(T home,T self,java.util.function.Predicate<T> safe) {
        if(home!=null && safe.test(home)) return Optional.of(home);
        return self!=null && safe.test(self)?Optional.of(self):Optional.empty();
    }
    public static String startAcknowledgement(Kind kind,boolean local,boolean correction) {
        if(correction) return "好，我改到那边继续。";
        return local?(kind==Kind.COLLECT_WOOD?"好，我先从我这边开始采集。":"好，我先从我这边开始挖。") : "好，我去那边开工。";
    }

    private static SiteKind site(String label) {
        return "前哨站".equals(label)?SiteKind.OUTPOST:SiteKind.HOSTILE_SITE;
    }
}
