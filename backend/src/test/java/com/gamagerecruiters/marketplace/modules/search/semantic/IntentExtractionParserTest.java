package com.gamagerecruiters.marketplace.modules.search.semantic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.modules.search.semantic.IntentExtractionParser.ExtractedIntent;

class IntentExtractionParserTest {

    private IntentExtractionParser parser;

    @BeforeEach
    void setUp() {
        parser = new IntentExtractionParser(new ObjectMapper());
    }

    @Test
    void parsesStrictPayload() {
        ExtractedIntent intent = parser.parse("""
                {
                  "normalizedQuery": "affordable electrician in Colombo",
                  "filters": {
                    "category": "Electrical",
                    "location": "ignored",
                    "maxPrice": 5000.50,
                    "verified": true,
                    "minRating": 4,
                    "date": "2026-12-01"
                  },
                  "assumptions": ["Used active categories"],
                  "unsupported": ["distance"]
                }
                """);

        assertThat(intent.normalizedQuery()).isEqualTo("affordable electrician in Colombo");
        assertThat(intent.filters().category()).isEqualTo("Electrical");
        assertThat(intent.filters().maxPrice()).isEqualByComparingTo(new BigDecimal("5000.50"));
        assertThat(intent.filters().verified()).isTrue();
        assertThat(intent.filters().minRating()).isEqualTo(4);
        assertThat(intent.filters().date()).isEqualTo("2026-12-01");
        assertThat(intent.assumptions()).containsExactly("Used active categories");
        assertThat(intent.unsupported()).containsExactly("distance");
    }

    @Test
    void rejectsUnknownRootFieldWithoutEchoingRawOutput() {
        assertThatThrownBy(() -> parser.parse("{\"normalizedQuery\":\"q\",\"surprise\":\"RAW-MARKER\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid semantic intent payload")
                .hasMessageNotContaining("RAW-MARKER");
    }

    @Test
    void rejectsUnknownFilterAndMarkdownWithoutEchoingRawOutput() {
        assertThatThrownBy(() -> parser.parse("""
                {"normalizedQuery":"q","filters":{"secret":"RAW-MARKER"}}
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid semantic intent payload")
                .hasMessageNotContaining("RAW-MARKER");

        assertThatThrownBy(() -> parser.parse("```json\n{\"normalizedQuery\":\"q\"}\n```"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid semantic intent payload");
    }

    @Test
    void rejectsInvalidScalarValues() {
        assertThatThrownBy(() -> parser.parse("{\"normalizedQuery\":\"q\",\"filters\":{\"maxPrice\":-1}}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse("{\"normalizedQuery\":\"q\",\"filters\":{\"minRating\":9}}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ignoresUnsupportedDateAndAcceptsObjectAssumptions() {
        ExtractedIntent intent = parser.parse("""
                {
                  "normalizedQuery": "plumber this weekend",
                  "filters": {"date": "this weekend"},
                  "assumptions": {},
                  "unsupported": ["availability date"]
                }
                """);

        assertThat(intent.filters().date()).isNull();
        assertThat(intent.assumptions()).isEmpty();
        assertThat(intent.unsupported()).containsExactly("availability date");
    }

    @Test
    void acceptsMissingOptionalFields() {
        ExtractedIntent intent = parser.parse("{\"normalizedQuery\":\"plumber\"}");

        assertThat(intent.filters()).isEqualTo(
                new com.gamagerecruiters.marketplace.modules.search.dto.SemanticFilters(
                        null, null, null, false, null, null));
        assertThat(intent.assumptions()).isEmpty();
        assertThat(intent.unsupported()).isEmpty();
    }
}
