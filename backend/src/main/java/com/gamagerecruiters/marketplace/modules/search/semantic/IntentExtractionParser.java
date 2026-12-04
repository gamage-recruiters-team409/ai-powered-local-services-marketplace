package com.gamagerecruiters.marketplace.modules.search.semantic;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticFilters;

@Component
class IntentExtractionParser {

    static final int MAX_TEXT_CHARS = 120;

    private static final String INVALID_MESSAGE = "Invalid semantic intent payload";
    private final ObjectMapper objectMapper;

    IntentExtractionParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    ExtractedIntent parse(String content) {
        if (content == null || content.isBlank()) {
            throw invalid();
        }
        JsonNode root = readJson(content);
        if (root == null || !root.isObject()) {
            throw invalid();
        }

        String normalizedQuery = text(root.get("normalizedQuery"), true);
        if (normalizedQuery == null || normalizedQuery.isBlank()) {
            throw invalid();
        }
        normalizedQuery = cap(normalizedQuery);

        JsonNode filtersNode = root.get("filters");
        if (filtersNode != null && !filtersNode.isNull() && !filtersNode.isObject()) {
            filtersNode = null;
        }

        SemanticFilters filters = new SemanticFilters(
                optionalText(filtersNode, "category", 100),
                optionalText(filtersNode, "location", MAX_TEXT_CHARS),
                decimal(filtersNode, "maxPrice"),
                booleanValue(filtersNode, "verified"),
                integer(filtersNode, "minRating"),
                date(filtersNode, "date")
        );
        List<String> assumptions = textList(root.get("assumptions"));
        List<String> unsupported = textList(root.get("unsupported"));
        return new ExtractedIntent(normalizedQuery, filters, assumptions, unsupported);
    }

    private JsonNode readJson(String content) {
        String candidate = content.trim();
        if (candidate.startsWith("```")) {
            int firstBreak = candidate.indexOf('\n');
            int lastFence = candidate.lastIndexOf("```");
            if (firstBreak >= 0 && lastFence > firstBreak) {
                candidate = candidate.substring(firstBreak + 1, lastFence).trim();
            }
        }
        try {
            return objectMapper.readTree(candidate);
        } catch (Exception failure) {
            int start = candidate.indexOf('{');
            int end = candidate.lastIndexOf('}');
            if (start >= 0 && end > start) {
                try {
                    return objectMapper.readTree(candidate.substring(start, end + 1));
                } catch (Exception ignored) {
                    throw invalid();
                }
            }
            throw invalid();
        }
    }

    private String optionalText(JsonNode node, String field, int maxLength) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw invalid();
        }
        String text = value.asText().replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) {
            return null;
        }
        return text.length() > maxLength ? text.substring(0, maxLength) : text;
    }

    private BigDecimal decimal(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            throw invalid();
        }
        BigDecimal number = value.decimalValue();
        if (number.signum() < 0) {
            throw invalid();
        }
        return number;
    }

    private boolean booleanValue(JsonNode node, String field) {
        if (node == null) {
            return false;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return false;
        }
        if (!value.isBoolean()) {
            throw invalid();
        }
        return value.asBoolean();
    }

    private Integer integer(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalid();
        }
        int number = value.asInt();
        if (number < 1 || number > 5) {
            throw invalid();
        }
        return number;
    }

    private String date(JsonNode node, String field) {
        String value = optionalText(node, field, 10);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value).toString();
        } catch (DateTimeParseException failure) {
            return null;
        }
    }

    private List<String> textList(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (node.isObject()) {
            if (node.isEmpty()) {
                return List.of();
            }
            List<String> values = new ArrayList<>();
            Iterator<JsonNode> elements = node.elements();
            while (elements.hasNext() && values.size() < 5) {
                JsonNode element = elements.next();
                if (element.isTextual()) {
                    String value = element.asText().replaceAll("\\s+", " ").trim();
                    if (!value.isEmpty()) {
                        values.add(cap(value));
                    }
                }
            }
            return List.copyOf(values);
        }
        if (!node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode element : node) {
            if (values.size() >= 5) {
                break;
            }
            if (element.isTextual()) {
                String value = element.asText().replaceAll("\\s+", " ").trim();
                if (!value.isEmpty()) {
                    values.add(cap(value));
                }
            }
        }
        return List.copyOf(values);
    }

    private String text(JsonNode node, boolean optional) {
        if (node == null || node.isNull()) {
            if (optional) {
                return null;
            }
            throw invalid();
        }
        if (!node.isTextual()) {
            throw invalid();
        }
        return node.asText().replaceAll("\\s+", " ").trim();
    }

    private String cap(String value) {
        return value.length() > MAX_TEXT_CHARS ? value.substring(0, MAX_TEXT_CHARS) : value;
    }

    private IllegalArgumentException invalid() {
        return new IllegalArgumentException(INVALID_MESSAGE);
    }

    record ExtractedIntent(
            String normalizedQuery,
            SemanticFilters filters,
            List<String> assumptions,
            List<String> unsupported
    ) {
        ExtractedIntent {
            assumptions = assumptions == null ? List.of() : List.copyOf(assumptions);
            unsupported = unsupported == null ? List.of() : List.copyOf(unsupported);
        }
    }
}
