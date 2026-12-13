package dev.cloudflight.ui.warehouse;

import dev.cloudflight.HubWarehouse;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

/** Keep the typed prefix while Tab cycles through online player IDs. */
final class PlayerIdSuggestions {
    private String prefix = "", value = "";
    private List<String> matches = List.of();
    private int selected = -1;

    void update(String input, Collection<String> online) {
        if (!input.equals(value)) {
            prefix = input;
            selected = -1;
        }
        var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (String name : online) {
            if (HubWarehouse.validPlayerId(name) && name.regionMatches(true, 0, prefix, 0, prefix.length())) names.add(name);
        }
        List<String> next = List.copyOf(names);
        if (!next.equals(matches)) {
            String previous = selected < 0 ? null : matches.get(selected);
            matches = next;
            selected = previous == null ? -1 : matches.indexOf(previous);
        }
        value = input;
    }

    List<String> matches() { return matches; }

    String suffix() {
        if (matches.isEmpty()) return null;
        String name = selected < 0 ? matches.getFirst() : matches.get(selected);
        return name.length() > value.length() && name.regionMatches(true, 0, value, 0, value.length())
            ? name.substring(value.length()) : null;
    }

    String complete(boolean backwards) {
        if (matches.isEmpty()) return null;
        if (selected < 0) selected = matches.indexOf(value);
        selected = selected < 0 ? (backwards ? matches.size() - 1 : 0)
            : Math.floorMod(selected + (backwards ? -1 : 1), matches.size());
        String name = matches.get(selected);
        if (name.equals(value)) return null;
        value = name;
        return name;
    }

    void clear() {
        prefix = value = "";
        matches = List.of();
        selected = -1;
    }
}
