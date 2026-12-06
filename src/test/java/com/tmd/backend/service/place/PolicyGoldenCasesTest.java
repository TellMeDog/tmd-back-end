package com.tmd.backend.service.place;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmd.backend.common.PetInfoStatus;
import com.tmd.backend.domain.place.Place;
import com.tmd.backend.domain.place.PlacePetInfo;
import com.tmd.backend.domain.place.policy.PetPolicyAnalysis;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyGoldenCasesTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final PlacePetPolicyClassifier classifier = new PlacePetPolicyClassifier();
    private static final List<String> COLUMNS = List.of("access_scope", "all_breeds_allowed",
        "dangerous_breed_allowed", "dangerous_breed_allowed_condition", "max_weight_kg",
        "weight_limit_type", "leash_required", "muzzle_required", "kennel_required",
        "advance_inquiry_required", "max_pet_count", "default_policy");

    @TestFactory
    Stream<DynamicTest> sharedGoldenCases() throws IOException {
        try (var input = getClass().getResourceAsStream("/policy/golden-cases.json")) {
            assertThat(input).isNotNull();
            JsonNode cases = mapper.readTree(input);
            return StreamSupport.stream(cases.spliterator(), false)
                .map(testCase -> DynamicTest.dynamicTest(testCase.path("name").asText(), () -> verify(testCase)));
        }
    }

    private void verify(JsonNode testCase) {
        Place place = Place.create("golden", null, null, null, "장소", 127.0, 37.0,
            null, null, "version", null, null, null, null, null);
        ReflectionTestUtils.setField(place, "id", 1L);
        JsonNode source = testCase.path("input");
        PlacePetInfo info = PlacePetInfo.empty(place,
            PetInfoStatus.valueOf(source.path("status").asText("SUCCESS")));
        source.properties().forEach(entry -> {
            if (!entry.getKey().equals("status")) {
                ReflectionTestUtils.setField(info, camel(entry.getKey()), entry.getValue().isNull() ? null : entry.getValue().asText());
            }
        });
        var result = classifier.classify(info);
        Map<String, Object> expected = new LinkedHashMap<>();
        COLUMNS.forEach(column -> expected.put(column, null));
        expected.put("access_scope", "UNKNOWN");
        expected.put("weight_limit_type", "UNKNOWN");
        testCase.path("expected").properties().forEach(entry -> {
            JsonNode value = entry.getValue();
            expected.put(entry.getKey(), value.isNumber() ? value.doubleValue()
                : value.isBoolean() ? value.booleanValue() : value.isNull() ? null : value.asText());
        });
        PetPolicyAnalysis analysis = result.analysis();
        JsonNode actual = mapper.valueToTree(analysis);
        for (String column : COLUMNS) {
            JsonNode value = actual.path(camel(column));
            Object normalized = value.isNumber() ? value.doubleValue()
                : value.isBoolean() ? value.booleanValue() : value.isNull() ? null : value.asText();
            assertThat(normalized).as(column).isEqualTo(expected.get(column));
        }
        assertThat(result.reviewReasons()).containsExactlyInAnyOrderElementsOf(strings(testCase.path("review_reasons")));
        assertThat(result.yellowReasons()).containsExactlyInAnyOrderElementsOf(strings(testCase.path("yellow_reasons")));
    }

    private static List<String> strings(JsonNode node) {
        return StreamSupport.stream(node.spliterator(), false).map(JsonNode::asText).toList();
    }

    private static String camel(String snake) {
        String[] words = snake.split("_");
        StringBuilder result = new StringBuilder(words[0]);
        for (int i = 1; i < words.length; i++) {
            result.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
        }
        return result.toString();
    }
}
