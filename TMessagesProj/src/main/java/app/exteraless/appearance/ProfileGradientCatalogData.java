package app.exteraless.appearance;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

final class ProfileGradientCatalogData {
    static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_PROFILES = 2048;

    private ProfileGradientCatalogData() {}

    static Map<Long, GradientStops> parse(String json) throws IOException {
        if (json.length() > MAX_BYTES) {
            throw new IOException("Gradient catalog exceeds size limit");
        }
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            boolean version = false;
            Map<Long, GradientStops> profiles = null;
            while (reader.hasNext()) {
                switch (reader.nextName()) {
                    case "schema" -> {
                        if (version || reader.peek() != JsonToken.NUMBER || !"1".equals(reader.nextString())) {
                            throw new IOException("Unsupported gradient catalog schema");
                        }
                        version = true;
                    }
                    case "profiles" -> {
                        if (profiles != null) throw new IOException("Duplicate profiles object");
                        profiles = readProfiles(reader);
                    }
                    default -> throw new IOException("Unknown gradient catalog field");
                }
            }
            reader.endObject();
            if (!version || profiles == null || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("Incomplete gradient catalog");
            }
            return Collections.unmodifiableMap(profiles);
        } catch (IllegalStateException | NumberFormatException exception) {
            throw new IOException("Invalid gradient catalog", exception);
        }
    }

    private static Map<Long, GradientStops> readProfiles(JsonReader reader) throws IOException {
        Map<Long, GradientStops> profiles = new HashMap<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String key = reader.nextName();
            if (profiles.size() == MAX_PROFILES || !key.matches("[1-9][0-9]{0,18}") || reader.peek() != JsonToken.STRING) {
                throw new IOException("Invalid gradient profile");
            }
            long id = Long.parseLong(key);
            String data = reader.nextString();
            GradientStops stops = GradientStops.decode(data, 0);
            if (stops.size() < 2 || !stops.encode().equals(data) || profiles.put(id, stops) != null) {
                throw new IOException("Invalid or duplicate published gradient");
            }
        }
        reader.endObject();
        return profiles;
    }

    static String exportEntry(long userId, GradientStops stops, int base, int foreground) {
        GradientStops actualColors = stops.withColors(new GradientField(stops, base, foreground).colors);
        return "{\"schema\":1,\"profiles\":{\"" + userId + "\":\"" + actualColors.encode() + "\"}}";
    }
}
