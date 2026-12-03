package dev.cloudflight;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Builds search text from Unicode reading data, without a transliteration library. */
public final class HubItemSearch {
    private static final Map<Integer,String> READINGS = load();
    private HubItemSearch() {}
    private static Map<Integer,String> load() {
        Map<Integer,String> result = new HashMap<>();
        InputStream resource = HubItemSearch.class.getResourceAsStream("/assets/flight_console/mandarin.tsv");
        if (resource == null) return Map.of();
        try (BufferedReader input = new BufferedReader(new InputStreamReader(resource,StandardCharsets.UTF_8))) {
            String line;
            while ((line=input.readLine())!=null) {
                if (line.startsWith("#")) continue;
                int tab=line.indexOf('\t'); if (tab<1) continue;
                String reading=line.substring(0,tab);
                line.substring(tab+1).codePoints().forEach(code -> result.putIfAbsent(code,reading));
            }
        } catch (IOException error) { return Map.of(); }
        return Map.copyOf(result);
    }
    public static String terms(String value) {
        StringBuilder full=new StringBuilder(), initials=new StringBuilder();
        value.codePoints().forEach(code -> {
            String syllable=READINGS.get(code);
            if (syllable==null) { full.appendCodePoint(code); initials.appendCodePoint(code); }
            else { full.append(syllable); initials.append(syllable.charAt(0)); }
        });
        return (value + " " + full + " " + initials).toLowerCase(Locale.ROOT);
    }
}
