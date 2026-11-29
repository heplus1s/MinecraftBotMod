package dev.societybots.core;

import java.util.*;
import java.util.function.Predicate;

/** Readable Bank labels for staff estimates; this catalog does not alter a signed payment. */
public final class StaffCurrencies {
    public static final int MAX=96;
    public static final int MAX_LABEL=64;
    private StaffCurrencies() {}
    public record Choice(String id,String name) {
        public Choice {
            if(id==null || !id.matches("[a-z][a-z0-9_]{0,39}|personal:[0-9a-f-]{36}"))
                throw new IllegalArgumentException("currency id");
            if(name==null) throw new IllegalArgumentException("currency name");
            name=name.replaceAll("[\\p{C}§]","").strip();
            if(name.isBlank()) throw new IllegalArgumentException("currency name");
            if(name.length()>MAX_LABEL) {
                int end=Character.isHighSurrogate(name.charAt(MAX_LABEL-1))?MAX_LABEL-1:MAX_LABEL;
                name=name.substring(0,end);
            }
        }
    }
    public static List<Choice> select(List<Choice> rows,String current,Predicate<String> quoted) {
        var sorted=new LinkedHashMap<String,Choice>();
        rows.stream().sorted(Comparator.comparingInt((Choice row)->row.id().equals(current)?0:row.id().equals("note")?1:2))
                .forEach(row->sorted.putIfAbsent(row.id(),row));
        return sorted.values().stream().filter(row->quoted.test(row.id())).limit(MAX).toList();
    }
}
