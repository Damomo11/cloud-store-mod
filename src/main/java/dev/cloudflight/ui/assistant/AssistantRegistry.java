package dev.cloudflight.ui.assistant;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Ordered registry of AssistantFeature modules for easy extensibility. */
public final class AssistantRegistry {
    private final Map<String, AssistantFeature> features = new LinkedHashMap<>();

    public void register(AssistantFeature feature) {
        if (feature == null || feature.id() == null || feature.id().isBlank()) {
            throw new IllegalArgumentException("Feature id must not be blank");
        }
        features.put(feature.id(), feature);
    }

    public boolean unregister(String id) {
        return features.remove(id) != null;
    }

    public List<AssistantFeature> all() {
        return Collections.unmodifiableList(new ArrayList<>(features.values()));
    }

    public List<AssistantFeature> filter(String query) {
        if (query == null || query.isBlank()) return all();
        String needle = query.strip().toLowerCase(Locale.ROOT);
        List<AssistantFeature> out = new ArrayList<>();
        for (AssistantFeature f : features.values()) {
            String hay = (f.title() + " " + f.description() + " " + f.searchKeywords()).toLowerCase(Locale.ROOT);
            if (hay.contains(needle)) out.add(f);
        }
        return out;
    }

    public int size() {
        return features.size();
    }
}
