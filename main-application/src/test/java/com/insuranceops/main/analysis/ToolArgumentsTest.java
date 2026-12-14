package com.insuranceops.main.analysis;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import static com.insuranceops.main.analysis.AnalysisMetrics.Scope;
import static com.insuranceops.main.analysis.ToolArguments.Validation.*;
import static org.assertj.core.api.Assertions.assertThat;

class ToolArgumentsTest {
    @Test
    void distinguishesBlankJsonEncodedAndMalformedArguments() {
        assertThat(ToolArguments.shape(null)).isEqualTo("missing");
        assertThat(ToolArguments.shape(" ")).isEqualTo("blank chars=1");
        assertThat(ToolArguments.shape("null")).isEqualTo("NULL");
        assertThat(ToolArguments.shape("[]")).isEqualTo("ARRAY items=0");
        assertThat(ToolArguments.shape("\"{}\"")).isEqualTo("json-string inner=OBJECT fields={} unknownFieldTypes={}");
        assertThat(ToolArguments.shape("{}{}")).startsWith("malformed-json");
    }

    @Test
    void describesKnownKeysAndTypesWithoutLoggingValuesOrUnknownKeys() {
        var shape = ToolArguments.shape("""
                {"scope":{"account":"private-token"},"from":"private-date","limit":123,
                 "user@example.test":"private-name","other-key":false}
                """);
        assertThat(shape).isEqualTo("OBJECT fields={from=STRING, limit=NUMBER, scope=OBJECT} "
                + "unknownFieldTypes={BOOLEAN=1, STRING=1}");
        assertThat(shape).doesNotContain("account", "private", "123", "user@example.test", "other-key");
    }

    @Test
    void acceptsOptionalExactEchoesAndAnExplicitNullForAllProducts() {
        var scope = new Scope(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"), null,
                LocalDate.parse("2026-12-14"));
        assertThat(ToolArguments.validateScope("{}", scope)).isEqualTo(VALID);
        assertThat(ToolArguments.validateScope("{\"product\":null,\"asOf\":\"2026-12-14\"}", scope)).isEqualTo(VALID);
        assertThat(ToolArguments.validateScope("{\"product\":\"all\"}", scope)).isEqualTo(PRODUCT_MISMATCH);
        assertThat(ToolArguments.validateScope("{\"from\":null}", scope)).isEqualTo(FROM_MISMATCH);
    }
}
