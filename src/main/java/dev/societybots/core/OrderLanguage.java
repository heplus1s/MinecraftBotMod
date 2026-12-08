package dev.societybots.core;

import java.text.Normalizer;

/** Small shared chat cleanup; no names, locations or permissions are invented. */
public final class OrderLanguage {
    private OrderLanguage() {}
    public static String normalize(String input) {
        if(input==null) return "";
        return Normalizer.normalize(input,Normalizer.Form.NFKC)
                .replace('，',',').replace('。','.').replace('、',',')
                .replace('：',':').replace('；',';').replaceAll("[\\s\\p{Z}]+"," ").strip();
    }
    public static String body(String input) {
        return normalize(input).replaceAll("^[ @,!:;.]+|[ ,!:;.]+$","")
                .replaceFirst("^(?:(?:麻烦|请|帮我|给我)\\s*)+","")
                .replaceFirst("(?:吧|呀|啊|啦|好吗|好么)[.!]*$","").strip()
                .replaceAll("^[ ,:]+|[ ,!:;.]+$","");
    }
    public static boolean unsafeRequest(String text) {
        return normalize(text).matches(".*(?:[?？\"“”「」]|不要|不用|别|不许|取消|停止|如果|假如|举例|复述|说过|怎么|为什么|是什么|要不要|可以吗|能不能).*");
    }
}
