package com.insuranceops.main.analysis;

import java.util.Set;
import java.util.TreeMap;

import com.insuranceops.main.analysis.AnalysisMetrics.Scope;
import tools.jackson.databind.JsonNode;

import static com.insuranceops.main.analysis.AnalysisModel.JSON;

final class ToolArguments {
    static final String SCOPE_SCHEMA = """
            {"type":"object","properties":{
              "from":{"type":"string","format":"date","description":"Echo the selected start date exactly."},
              "to":{"type":"string","format":"date","description":"Echo the selected end date exactly."},
              "product":{"type":["string","null"],"enum":["VEHICLE","HOME",null],
                         "description":"Echo the selected product exactly, or null for all products."},
              "asOf":{"type":"string","format":"date","description":"Echo the server's evaluation date exactly."}
            },"additionalProperties":false}
            """;
    private static final int ARGUMENT_LIMIT = 512;
    private static final int INSPECTION_LIMIT = 4096;
    // A provider can place personal data in a key as well as in a value.
    private static final Set<String> SAFE_KEYS = Set.of("args", "arguments", "input", "parameters", "name", "type",
            "properties", "required", "additionalProperties", "scope", "from", "to", "product", "asOf", "query", "limit");

    private ToolArguments() {}

    enum Validation {
        VALID, INVALID_JSON, UNSUPPORTED_FIELD, FROM_MISMATCH, TO_MISMATCH, PRODUCT_MISMATCH, AS_OF_MISMATCH
    }

    static Validation validateScope(String arguments, Scope scope) {
        if (arguments == null || arguments.length() > ARGUMENT_LIMIT) return Validation.INVALID_JSON;
        try {
            var node = JSON.readTree(arguments);
            if (!node.isObject()) return Validation.INVALID_JSON;
            for (var field : node.properties()) {
                var value = field.getValue();
                var check = switch (field.getKey()) {
                    case "from" -> match(value, scope.from().toString(), Validation.FROM_MISMATCH);
                    case "to" -> match(value, scope.to().toString(), Validation.TO_MISMATCH);
                    case "product" -> match(value, scope.product() == null ? null : scope.product().name(), Validation.PRODUCT_MISMATCH);
                    case "asOf" -> match(value, scope.asOf().toString(), Validation.AS_OF_MISMATCH);
                    default -> Validation.UNSUPPORTED_FIELD;
                };
                if (check != Validation.VALID) return check;
            }
            return Validation.VALID;
        } catch (RuntimeException invalid) {
            return Validation.INVALID_JSON;
        }
    }

    private static Validation match(JsonNode value, String expected, Validation mismatch) {
        boolean matches = expected == null ? value.isNull() : value.isString() && expected.equals(value.asString());
        return matches ? Validation.VALID : mismatch;
    }

    record ScopeEcho(String from, String to, String product, String asOf) {}

    static String shape(String arguments) {
        if (arguments == null) return "missing";
        if (arguments.length() > INSPECTION_LIMIT) return "oversized chars=" + arguments.length();
        if (arguments.isBlank()) return "blank chars=" + arguments.length();
        try {
            var node = JSON.readTree(arguments);
            if (node.isString()) {
                var inner = node.asString();
                if (inner.isBlank()) return "json-string inner=blank";
                try {
                    return "json-string inner=" + describe(JSON.readTree(inner));
                } catch (RuntimeException invalid) {
                    return "json-string inner=non-json";
                }
            }
            return describe(node);
        } catch (RuntimeException invalid) {
            return "malformed-json chars=" + arguments.length();
        }
    }

    private static String describe(JsonNode node) {
        if (!node.isObject()) {
            return node.getNodeType() + (node.isArray() ? " items=" + node.size() : "");
        }
        var fields = new TreeMap<String, String>();
        var unknownTypes = new TreeMap<String, Integer>();
        node.properties().forEach(field -> {
            String type = field.getValue().getNodeType().name();
            if (SAFE_KEYS.contains(field.getKey())) {
                fields.put(field.getKey(), type);
            } else {
                unknownTypes.merge(type, 1, Integer::sum);
            }
        });
        return "OBJECT fields=" + fields + " unknownFieldTypes=" + unknownTypes;
    }
}
