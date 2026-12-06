package com.astudillo.billing.shared.adapter.http;

import com.astudillo.billing.shared.application.Change;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Set;

/** Explicit transport parsing prevents numeric coercion and distinguishes omitted PATCH members. */
public final class JsonFields {
    private final JsonNode object;

    public JsonFields(JsonNode object, String... allowed) {
        if (object == null || !object.isObject()) throw UseCaseFailure.invalid("body", "A JSON object is required.");
        this.object = object;
        Set<String> names = Set.of(allowed);
        object.fieldNames().forEachRemaining(name -> {
            if (!names.contains(name)) throw UseCaseFailure.invalid(name, "This field is not accepted.");
        });
    }

    public String text(String field) {
        JsonNode node = object.get(field);
        if (node == null || node.isNull()) return null;
        if (!node.isTextual()) throw UseCaseFailure.invalid(field, "A string is required.");
        return node.textValue();
    }

    public boolean bool(String field, boolean defaultValue) {
        if (!object.has(field)) return defaultValue;
        JsonNode node = object.get(field);
        if (!node.isBoolean()) throw UseCaseFailure.invalid(field, "A boolean is required.");
        return node.booleanValue();
    }

    public <E extends Enum<E>> E choice(String field, Class<E> type, E defaultValue) {
        if (!object.has(field)) return defaultValue;
        String value = text(field);
        try { return Enum.valueOf(type, value); }
        catch (IllegalArgumentException | NullPointerException e) {
            throw UseCaseFailure.invalid(field, "Unknown or missing value.");
        }
    }

    public Change<String> textChange(String field) {
        return object.has(field) ? Change.supplied(text(field)) : Change.absent();
    }

    public Change<Boolean> booleanChange(String field) {
        return object.has(field) ? Change.supplied(bool(field, false)) : Change.absent();
    }

    public <E extends Enum<E>> Change<E> choiceChange(String field, Class<E> type) {
        return object.has(field) ? Change.supplied(choice(field, type, null)) : Change.absent();
    }
}
