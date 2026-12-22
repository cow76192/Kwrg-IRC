package me.cookie.kwrg.util.skyblock;

import java.util.regex.Pattern;

public final class HypixelText {

    private static final Pattern ANY_CODE = Pattern.compile("\u00a7.");

    private HypixelText() {
    }

    public static String strip(String text) {
        if (text == null) return null;
        return ANY_CODE.matcher(text).replaceAll("");
    }
}
