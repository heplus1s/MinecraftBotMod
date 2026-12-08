package dev.societybots.core;

import java.util.Optional;
import java.util.regex.Pattern;

/** Only an explicit player-addressed request becomes a typed suggested work order. */
public final class ProfessionOrderText {
    public record Request(String bot,String site,String verb,int quantity,String variant,String destination,boolean allInventory) {
        public Request(String bot,String site,String verb,int quantity,String variant,String destination) {
            this(bot,site,verb,quantity,variant,destination,false);
        }
    }
    public static final String SMELT_IRON="smelt:raw_iron->iron_ingot";
    private static final String LABEL="[\\p{L}\\p{N}_-]{1,24}";
    private static final String VARIANT="[\\p{L}\\p{N}_:./-]{1,64}";
    private static final Pattern NORMAL=Pattern.compile("^[@＠]([\\p{L}\\p{N}_]{1,24})\\s*[，,：:]?\\s*(?:请)?(?:去|到|在)\\s*("+LABEL+"?)\\s*(?:给我|帮我)?\\s*(做工|工作|种地|种田|耕作|开垦|播种|收割|钓鱼|剪羊毛|喂养|繁殖|盘点|加工|做账)(?:\\s*([1-9][0-9]?)\\s*次?)?(?:\\s+("+VARIANT+"))?[。.!！]?$");
    private static final Pattern NATURAL_CRAFT=Pattern.compile("^[@＠]([\\p{L}\\p{N}_]{1,24})\\s*[，,：:]?\\s*(?:请)?(?:(?:去|到|在)\\s*("+LABEL+"?)\\s*[,，]?\\s*)?(?:帮我|给我)?\\s*(?:做|制作|合成|整)\\s*(?:([1-9][0-9]?|[一二两三四五六七八九十])\\s*(?:把|件|个|批)\\s*)?("+VARIANT+")[。.!！]?$");
    private static final Pattern TRANSFER=Pattern.compile("^[@＠]([\\p{L}\\p{N}_]{1,24})\\s*[，,：:]?\\s*(?:请)?从\\s*("+LABEL+")\\s*搬运\\s+("+VARIANT+")\\s+([1-9][0-9]?)\\s*件\\s*(?:到|至)\\s*("+LABEL+")[。.!！]?$");
    private static final Pattern ADDRESSED=Pattern.compile("^@([\\p{L}\\p{N}_]{1,24})[ ,:]+(.+)$");
    private static final Pattern NEARBY_FARM=Pattern.compile("在(旁边|这里|附近)开(?:块|一块)地种小麦");
    private static final Pattern NATURAL_TRANSFER=Pattern.compile("把这边箱子的东西搬到("+LABEL+")");
    private static final Pattern STEWARD_DISPATCH=Pattern.compile("把闲着的轻量工人派去("+LABEL+")");

    private ProfessionOrderText() {}
    public static String farmVariant(String verb,String variant) {
        return switch(verb) {
            case "开垦" -> variant.isEmpty() ? "till" : "";
            case "播种" -> "sow:"+variant;
            case "收割" -> "harvest:"+variant;
            default -> variant;
        };
    }

    public static String animalVariant(String verb,String variant) {
        return switch(verb) {
            case "喂养" -> "feed:"+variant;
            case "繁殖" -> "breed:"+variant;
            default -> variant;
        };
    }
    public static boolean supportsHusbandry(String mode) {
        if(mode==null) return false;
        if(java.util.Set.of("","shear","剪羊毛").contains(mode)) return true;
        int split=mode.indexOf(':');
        if(split<0 || !java.util.Set.of("feed","breed").contains(mode.substring(0,split))) return false;
        return mode.equals("feed:牛和羊") || java.util.Set.of("","羊","绵羊","牛","猪","鸡","兔","兔子","山羊").contains(mode.substring(split+1));
    }

    /** A two-species request performs one verified feed for each species. */
    public static String husbandryStep(String mode,int done) {
        return "feed:牛和羊".equals(mode)?done==0?"feed:牛":"feed:羊":mode;
    }
    public static Optional<LightTaskOrders.Task> stewardTask(Request request) {
        return "派工".equals(request.verb()) && request.destination().endsWith("农田")
                ?Optional.of(LightTaskOrders.Task.FARM):Optional.empty();
    }

    private static int count(String value) {
        if(value==null) return 1;
        if(value.length()==1) {
            if("两".equals(value)) return 2;
            int index="一二三四五六七八九十".indexOf(value);
            if(index>=0) return index+1;
        }
        return Integer.parseInt(value);
    }

    public static Optional<Request> read(String message) {
        if(message==null || message.length()>256 || OrderLanguage.unsafeRequest(message)) return Optional.empty();
        String text=OrderLanguage.normalize(message);
        var address=ADDRESSED.matcher(text);
        if(address.matches()) {
            String bot=address.group(1), body=OrderLanguage.body(address.group(2)).replaceFirst("[.!]+$", "");
            var farm=NEARBY_FARM.matcher(body);
            if(farm.matches()) return Optional.of(new Request(bot,"旁边".equals(farm.group(1))?"附近":farm.group(1),"种地",1,"小麦",""));
            if(body.matches("把成熟的(?:麦子|小麦)收了"))
                return Optional.of(new Request(bot,"","收割",1,"小麦",""));
            if(body.equals("给附近的羊剪羊毛"))
                return Optional.of(new Request(bot,"附近","剪羊毛",1,"shear",""));
            if(body.equals("钓几条鱼")) return Optional.of(new Request(bot,"","钓鱼",1,"fish",""));
            if(body.equals("喂一下牛和羊")) return Optional.of(new Request(bot,"","喂养",2,"牛和羊",""));
            if(body.equals("把包里的粗铁全烧成铁锭"))
                return Optional.of(new Request(bot,"","烧炼",0,SMELT_IRON,"",true));
            if(body.equals("把矿石拿去商店卖了")) return Optional.of(new Request(bot,"","卖货",0,"矿石","商店"));
            var dispatch=STEWARD_DISPATCH.matcher(body);
            if(dispatch.matches()) return Optional.of(new Request(bot,"","派工",0,"闲着的轻量工人",dispatch.group(1)));
            var transfer=NATURAL_TRANSFER.matcher(body);
            // Recognize the executor, but leave item/count unresolved rather than inventing cargo authority.
            if(transfer.matches()) return Optional.of(new Request(bot,"这边箱子","搬运",0,"",transfer.group(1)));
        }
        var t=TRANSFER.matcher(text);
        if(t.matches()) return Optional.of(new Request(t.group(1),t.group(2),"搬运",Integer.parseInt(t.group(4)),t.group(3),t.group(5)));
        var craft=NATURAL_CRAFT.matcher(text);
        if(craft.matches()) return Optional.of(new Request(craft.group(1),craft.group(2)==null?"":craft.group(2),
                "加工",count(craft.group(3)),craft.group(4),""));
        var n=NORMAL.matcher(text);
        if(!n.matches()) return Optional.empty();
        return Optional.of(new Request(n.group(1),n.group(2),n.group(3),
                n.group(4)==null?0:Integer.parseInt(n.group(4)),n.group(5)==null?"":n.group(5),""));
    }

    public static boolean asksLightWorkerStatus(String text) {
        return text!=null && text.matches(".*(?:轻量|工人|人手).*(?:缺粮|停工|状态|情况).*|.*(?:缺粮|停工).*(?:轻量|工人|人手).*");
    }
}
