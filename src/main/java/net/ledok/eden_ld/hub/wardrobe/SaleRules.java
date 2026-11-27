package net.ledok.eden_ld.hub.wardrobe;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * A type's {@code rules.json} in the wardrobe folder ({@code themes/}, {@code backgrounds/}, later {@code titles/}):
 * who may use each item and whether it is for sale, keyed by id, in the order staff added them.
 * <pre>
 * { "eden_ld:aurora": { "locked": true, "groups": ["prime"], "hidden": false, "price": 500 } }
 * </pre>
 * Plain Java, so the format is unit-tested without a game; {@code hub.profile.LookRules} holds the live rules.
 */
public final class SaleRules {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** One item's rule: locked (else open to everyone), the groups it is open to, hidden from the picker, price (0 = not for sale). */
    public record Rule(String id, boolean locked, List<String> groups, boolean hidden, long price) {
    }

    private SaleRules() {
    }

    /** {@link #parse(String, BiConsumer)} ignoring bad entries. */
    public static Map<String, Rule> parse(String json) {
        return parse(json, (id, error) -> {
        });
    }

    /**
     * Reads a rules file; throws {@link JsonParseException} when the file as a whole isn't one. An entry that isn't a
     * rule (a typo in one hand edit) is skipped and handed to {@code badEntry}, so the kind's other rules still apply.
     */
    public static Map<String, Rule> parse(String json, BiConsumer<String, RuntimeException> badEntry) {
        String text = json.startsWith("\uFEFF") ? json.substring(1) : json;
        JsonElement root = JsonParser.parseString(text);
        if (!root.isJsonObject()) {
            throw new JsonParseException("A rules file must be a JSON object");
        }
        Map<String, Rule> rules = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
            try {
                rules.put(entry.getKey(), rule(entry.getKey(), entry.getValue().getAsJsonObject()));
            } catch (RuntimeException e) {
                badEntry.accept(entry.getKey(), e);
            }
        }
        return rules;
    }

    private static Rule rule(String id, JsonObject rule) {
        List<String> groups = new ArrayList<>();
        if (rule.has("groups")) {
            rule.getAsJsonArray("groups").forEach(group -> groups.add(group.getAsString()));
        }
        return new Rule(id, rule.has("locked") && rule.get("locked").getAsBoolean(), List.copyOf(groups),
                // Hidden unless the file says otherwise, as a locked look without a rule.
                !rule.has("hidden") || rule.get("hidden").getAsBoolean(),
                rule.has("price") ? Math.max(0, rule.get("price").getAsLong()) : 0);
    }

    public static String toJson(Collection<Rule> rules) {
        JsonObject root = new JsonObject();
        for (Rule rule : rules) {
            JsonObject entry = new JsonObject();
            entry.addProperty("locked", rule.locked());
            JsonArray groups = new JsonArray();
            rule.groups().forEach(groups::add);
            entry.add("groups", groups);
            entry.addProperty("hidden", rule.hidden());
            entry.addProperty("price", rule.price());
            root.add(rule.id(), entry);
        }
        return GSON.toJson(root);
    }
}
