package dev.societybots.core;

import java.util.regex.Pattern;

/** Shared presentation rules. Server-side authorisation does not depend on visible labels. */
public final class StaffUiFlow {
    private static final Pattern ACTIVITY_ID=Pattern.compile("^\\[([a-f0-9]{8})]");
    private static final Pattern CLI_TERMS=Pattern.compile("确认请输入 /botmod (?:dismiss|buyout|hiring) confirm [a-f0-9]{8}。?");
    private StaffUiFlow() {}
    public static String activity(String line) { return ACTIVITY_ID.matcher(line).replaceFirst("").stripLeading(); }
    public static String taskId(String line) {
        var match=ACTIVITY_ID.matcher(line);
        return match.find()?match.group(1):null;
    }
    public static String terms(String line) { return CLI_TERMS.matcher(line).replaceFirst("").strip(); }
    public static int marketRows(int height,int listings,boolean preview) {
        return preview?1:Math.max(1,Math.min(listings,Math.min(7,(height-133)/21)));
    }
}
