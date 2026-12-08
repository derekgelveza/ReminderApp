package com.derekgelvez.user.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Arrays;
import java.util.List;

/**
 * Stores a list of short strings in one text column, separated by the ASCII unit
 * separator (U+001F). Every string that reaches the database has already had control
 * characters stripped (see InputSanitizer / GuideOutputValidator), so the separator
 * can't be injected to forge extra items.
 */
@Converter
public class StringListConverter implements AttributeConverter<List<String>, String> {
    static final String SEP = "\u001F";

    @Override
    public String convertToDatabaseColumn(List<String> list) {
        if (list == null || list.isEmpty()) {
            return "";
        }
        return String.join(SEP, list.stream().map(s -> s.replace(SEP, "")).toList());
    }

    @Override
    public List<String> convertToEntityAttribute(String value) {
        if (value == null || value.isEmpty()) {
            return List.of();
        }
        return Arrays.asList(value.split(SEP, -1));
    }
}
