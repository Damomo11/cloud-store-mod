package dev.cloudflight.ui.warehouse;

import java.util.List;

public final class PlayerIdSuggestionsTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        var suggestions = new PlayerIdSuggestions();
        var online = List.of("MuyuBot", "Muuoa", "muuoa", "Alice", "Mu", "Mu 中文", "Mu;op", "Mu12345678901234567");
        suggestions.update("mu", online);
        check(suggestions.matches().equals(List.of("Muuoa", "MuyuBot")), "recommend canonical valid IDs once, ignoring prefix case");
        check("uoa".equals(suggestions.suffix()), "inline hint contains only the remaining ID suffix");
        check("Muuoa".equals(suggestions.complete(false)), "Tab completes the first matching ID");
        suggestions.update("Muuoa", online);
        check("MuyuBot".equals(suggestions.complete(false)), "subsequent Tab keeps the original prefix and cycles");
        suggestions.update("MuyuBot", online);
        check("Muuoa".equals(suggestions.complete(true)), "Shift+Tab cycles backwards");
        suggestions.update("Muuoa", online);
        check("MuyuBot".equals(suggestions.complete(true)), "reverse completion wraps around");

        suggestions.update("Ali", online);
        check("Alice".equals(suggestions.complete(false)), "manual edits reset the original completion prefix");
        suggestions.update("Alice", online);
        check(suggestions.complete(false) == null, "an already completed single match permits normal Tab focus navigation");
        suggestions.clear();
        suggestions.update("mu", online);
        check("MuyuBot".equals(suggestions.complete(true)), "first Shift+Tab selects the final match");
        suggestions.update("MuyuBot", List.of("Muuoa"));
        check(suggestions.suffix() == null, "a departed player's replacement is not appended to the completed ID");
        check("Muuoa".equals(suggestions.complete(false)), "online changes remove stale completion candidates");

        suggestions.clear();
        suggestions.update("", online);
        check(suggestions.matches().equals(List.of("Alice", "Muuoa", "MuyuBot")), "empty input recommends all valid online IDs");
        check("Alice".equals(suggestions.complete(false)), "empty input can be completed");
        suggestions.update("OfflinePlayer", online);
        check(suggestions.suffix() == null && suggestions.complete(false) == null, "unmatched manual IDs are left alone");
        suggestions.update("mu;op", online);
        check(suggestions.complete(false) == null, "invalid input cannot produce an automatic recipient");
        suggestions.update("Mu", List.of());
        check(suggestions.complete(false) == null, "missing connection data cannot retain online IDs from a prior server");
        System.out.println("Passed player ID recommendations, Tab cycling, edits, online changes and normal focus fallback");
    }
}
