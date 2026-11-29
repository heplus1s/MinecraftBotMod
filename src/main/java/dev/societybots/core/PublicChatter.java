package dev.societybots.core;

import java.util.regex.Pattern;

/** Limit ambient model input to ordinary public conversation, not commands or directed requests. */
public final class PublicChatter {
    private PublicChatter() {}
    public static final long PROBE_GAP=300, REPLY_GAP=900, BOT_GAP=2400;
    private static final Pattern TOPIC=Pattern.compile(
            ".*(?:[？?]|大家|有人|有没有|早上好|晚上好|早安|晚安|欢迎|服务器|建房|房子|下雨|村庄|种地).*");
    private static final Pattern PRIVATE_OR_ACTION=Pattern.compile(
            "(?i).*(?:[@＠§]|https?://|密码|验证码|私聊|手机号|住址|收款|转账|发薪|下令|去挖|帮我|给我采|清理.{0,12}(?:前哨站|敌对据点)|工单|[0-9]{7,}).*");
    public static boolean eligibleMessage(String line) {
        if(line==null || line.length()>180) return false;
        var text=line.strip();
        return !text.isEmpty() && !text.startsWith("/") && !text.startsWith("!") && !text.startsWith("！")
                && TOPIC.matcher(text).matches() && !PRIVATE_OR_ACTION.matcher(text).matches();
    }
    public static boolean eligibleLine(String line) {
        return line!=null && line.length()<=72 && !line.startsWith("/") && !line.startsWith("!")
                && !PRIVATE_OR_ACTION.matcher(line).matches() && ChatLine.cleanIdle(line).isPresent();
    }
}
