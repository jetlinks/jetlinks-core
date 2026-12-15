package org.jetlinks.core.metadata;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import org.hswebframework.web.exception.I18nSupportException;
import org.jetlinks.core.metadata.types.DateTimeType;
import org.jetlinks.core.metadata.types.LongType;
import org.jetlinks.core.metadata.types.ObjectType;
import org.jetlinks.core.things.relation.RelationSemantic;
import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class MetadataSemanticsTest {

    @Test
    public void valueKindsPreserveSourceVocabularyAndRejectConflictingDeclarations() {
        var property = MetadataSemantics.withPropertyRole(
            SimplePropertyMetadata.of("quantity", "Quantity", LongType.GLOBAL), PropertySemanticRole.result);
        assertTrue(MetadataSemantics.valueKind(property).isEmpty());
        assertSame(property, MetadataSemantics.withValueKind(property, "domain:available"));
        var decoded = new SimplePropertyMetadata();
        decoded.fromJson(JSON.parseObject(property.toJson().toJSONString()));
        assertEquals("domain:available", MetadataSemantics.valueKind(decoded).orElseThrow());
        assertEquals(PropertySemanticRole.result, MetadataSemantics.propertyRole(decoded).orElseThrow());
        assertSame(decoded, MetadataSemantics.withValueKind(decoded, "domain:available"));
        assertThrows(I18nSupportException.class, () -> MetadataSemantics.withValueKind(decoded, "forecast"));
        assertEquals("domain:available", MetadataSemantics.valueKind(decoded).orElseThrow());
    }

    static class TemperatureReading {
        @org.jetlinks.core.annotation.SemanticId("urn:example:temperature")
        @org.jetlinks.core.annotation.SemanticRole(PropertySemanticRole.result)
        double temperature;
    }

    @Test
    public void conceptReferencesRemainSeparateFromFieldIdentityRoleAndUnit() throws Exception {
        var property = SimplePropertyMetadata.of("temperature", "Temperature", LongType.GLOBAL);
        assertTrue(MetadataSemantics.semanticId(property).isEmpty());
        property.setExpands(org.jetlinks.core.utils.MetadataUtils.parseExpands(
            TemperatureReading.class.getDeclaredField("temperature")));
        assertSame(property, MetadataSemantics.withSemanticId(property, "urn:example:temperature"));
        var decoded = new SimplePropertyMetadata();
        decoded.fromJson(JSON.parseObject(property.toJson().toJSONString()));
        assertEquals("urn:example:temperature", MetadataSemantics.semanticId(decoded).orElseThrow());
        assertEquals("temperature", decoded.getId());
        assertEquals(PropertySemanticRole.result, MetadataSemantics.propertyRole(decoded).orElseThrow());
        var other = MetadataSemantics.withSemanticId(
            SimplePropertyMetadata.of("ambient", "Ambient", LongType.GLOBAL), "urn:example:temperature");
        assertNotEquals(decoded.getId(), other.getId());
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.withSemanticId(property, "urn:other")))
            .expectError(I18nSupportException.class).verify();
        assertEquals("urn:example:temperature", MetadataSemantics.semanticId(property).orElseThrow());
        property.expand(MetadataSemantics.SEMANTIC_ID_KEY, false);
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.semanticId(property)))
            .expectError(I18nSupportException.class).verify();
    }

    @Test
    public void relationClassificationsPreserveCustomTermsAndCanonicalMeaning() {
        var relation = new RelationMetadata();
        relation.setId("describes");
        relation.setTargetType("machine");
        assertTrue(MetadataSemantics.relationSemanticTerm(relation).isEmpty());
        MetadataSemantics.withRelationSemantic(relation, "urn:example:calibratedBy");
        relation.setReverse(true);
        var decoded = new RelationMetadata();
        decoded.fromJson(JSON.parseObject(relation.toJson().toJSONString()));
        assertEquals("urn:example:calibratedBy", MetadataSemantics.relationSemanticTerm(decoded).orElseThrow());
        assertTrue(MetadataSemantics.relationSemantic(decoded).isEmpty());
        assertTrue(decoded.isReverse());
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.withRelationSemantic(decoded, RelationSemantic.about)))
            .expectError(I18nSupportException.class).verify();
        var structural = MetadataSemantics.withRelationSemantic(new RelationMetadata(), RelationSemantic.structural);
        assertEquals(RelationSemantic.structural, MetadataSemantics.relationSemantic(structural).orElseThrow());
        assertFalse(structural.getExpands().containsKey("transitive"));
    }

    @org.jetlinks.core.annotation.EventSemantics(EventKind.data)
    static class TemperatureReport { }

    @Test
    public void eventKindsUseTheSameAnnotationAndDynamicEncodingWithoutInferringChanges() {
        var metadata = new SimpleEventMetadata();
        metadata.setId("temperature-report");
        metadata.setExpands(org.jetlinks.core.utils.MetadataUtils.parseExpands(TemperatureReport.class));
        assertEquals("data", metadata.getExpands().get("eventKind"));
        assertSame(metadata, MetadataSemantics.withEventKind(metadata, EventKind.data));
        var decoded = new SimpleEventMetadata();
        decoded.fromJson(JSON.parseObject(metadata.toJson().toJSONString()));
        assertEquals(EventKind.data, MetadataSemantics.eventKind(decoded).orElseThrow());
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.withEventKind(metadata, EventKind.objectLifecycle)))
            .expectError(I18nSupportException.class).verify();
        var custom = MetadataSemantics.withEventKind(new SimpleEventMetadata(), "urn:example:maintenance");
        decoded.fromJson(JSON.parseObject(custom.toJson().toJSONString()));
        assertEquals("urn:example:maintenance", MetadataSemantics.eventKindTerm(decoded).orElseThrow());
        assertTrue(MetadataSemantics.eventKind(decoded).isEmpty());
    }

    @Test
    public void dynamicDeclarationsShareAnnotationEncodingAndDefaultMergeRules() {
        var field = SimplePropertyMetadata.of("count", "Count", LongType.GLOBAL);
        field.expand("presentation", Map.of("primary", true, "future", "keep"));
        assertSame(field, MetadataSemantics.withPropertyRole(field, PropertySemanticRole.result));
        assertSame(field, MetadataSemantics.withObservation(field, new ObservationMapping("at", "valid")));
        assertEquals(Map.of("primary", true, "future", "keep", "observedAt", "at", "quality", "valid"),
            field.getExpand("presentation").orElseThrow());
        var type = new ObjectType();
        type.setProperties(List.of(field,
            SimplePropertyMetadata.of("at", "Time", LongType.GLOBAL),
            SimplePropertyMetadata.of("valid", "Quality", org.jetlinks.core.metadata.types.BooleanType.GLOBAL)));
        MetadataSemantics.validateOutput(type);
        var encoded = org.jetlinks.core.metadata.types.DataTypes.fromJsonNow(JSON.parseObject(type.toJson().toJSONString()));
        assertEquals(new ObservationMapping("at", "valid"), MetadataSemantics.observation(SemanticRecord.field(encoded, "count")));
        var model = new SimpleDeviceMetadata();
        assertSame(model, MetadataSemantics.withSemanticTypes(model, SemanticType.observation, SemanticType.result));
        assertEquals(java.util.Set.of(SemanticType.observation, SemanticType.result), MetadataSemantics.semanticTypes(model));
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.withObservation(field, new ObservationMapping("other", null))))
            .expectError(I18nSupportException.class).verify();
        assertEquals(new ObservationMapping("at", "valid"), MetadataSemantics.observation(field));
    }

    @Test
    public void should_preserve_alarm_roles_and_future_vocabulary() {
        SimpleDeviceMetadata model = new SimpleDeviceMetadata();
        model.setId("alarmOccurrence");
        model.expand("semanticTypes", Arrays.asList("event", "result", "urn:example:future"));
        SimplePropertyMetadata time = SimplePropertyMetadata.of("alarmTime", "发生时间", DateTimeType.GLOBAL);
        assertSame(DateTimeType.GLOBAL,
            time.expand(MetadataSemantics.PROPERTY_ROLE, "occurredAt").getValueType());
        model.addProperty(time);

        assertEquals(2, MetadataSemantics.semanticTypes(model).size());
        assertTrue(MetadataSemantics.semanticTypes(model).contains(SemanticType.event));
        assertEquals(PropertySemanticRole.occurredAt, MetadataSemantics.propertyRole(time).orElseThrow());
        JSONObject json = JSON.parseObject(model.toJson().toJSONString());
        assertTrue(json.getJSONObject("expands").getJSONArray("semanticTypes").contains("urn:example:future"));
        assertFalse(json.containsKey("relations"));
    }

    @Test
    public void enumNamesAreExactAndModelChangesRemainVisible() {
        SimpleFunctionMetadata function = new SimpleFunctionMetadata();
        function.expand("functionKind", "query");
        assertEquals(FunctionKind.query, MetadataSemantics.functionKind(function).orElseThrow());
        function.expand("functionKind", "QUERY");
        assertFalse(MetadataSemantics.functionKind(function).isPresent());
        function.expand("functionKind", "result");
        assertFalse(MetadataSemantics.functionKind(function).isPresent());
        SimplePropertyMetadata property = SimplePropertyMetadata.of("reading", "Reading", LongType.GLOBAL);
        property.expand("semanticRole", "value");
        assertEquals(PropertySemanticRole.result, MetadataSemantics.propertyRole(property).orElseThrow());
        assertEquals("value", MetadataSemantics.propertyRoleTerm(property).orElseThrow());
        property.expand("semanticRole", "query");
        assertFalse(MetadataSemantics.propertyRole(property).isPresent());
    }

    @Test
    public void should_not_classify_unknown_or_malformed_declarations() {
        SimpleFunctionMetadata function = new SimpleFunctionMetadata();
        function.expand("functionKind", "future-kind");
        assertFalse(MetadataSemantics.functionKind(function).isPresent());
        function.expand("functionKind", true);
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.functionKind(function)))
            .expectError(I18nSupportException.class).verify();
        SimpleDeviceMetadata model = new SimpleDeviceMetadata();
        model.expand("semanticTypes", "event");
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.semanticTypes(model)))
            .expectError(I18nSupportException.class).verify();
    }

    @Test
    public void should_roundtrip_relation_semantics_without_loading_related_types() {
        RelationMetadata relation = relation("about");
        relation.expand("future", Map.of("v", 1));
        SimpleDeviceMetadata model = new SimpleDeviceMetadata();
        model.setId("alarm-schema-v2");
        model.setRelationMetadata(Collections.singletonList(relation));
        SimpleDeviceMetadata decoded = new SimpleDeviceMetadata();
        decoded.fromJson(JSON.parseObject(model.toJson().toJSONString()));

        assertEquals("alarm-schema-v2", decoded.getId());
        RelationMetadata actual = decoded.getRelationMetadata("device").get(0);
        assertEquals(RelationSemantic.about, MetadataSemantics.relationSemantic(actual).orElseThrow());
        assertEquals(relation.toJson(), actual.toJson());
        assertTrue(actual.getExpands().get("future") instanceof Map);
    }

    @Test
    public void should_reject_conflicting_relations_in_combined_models() {
        SimpleDeviceMetadata first = new SimpleDeviceMetadata();
        first.setRelationMetadata(Collections.singletonList(relation("about")));
        SimpleDeviceMetadata second = new SimpleDeviceMetadata();
        second.setRelationMetadata(Collections.singletonList(relation("used")));
        StepVerifier.create(Mono.fromRunnable(() -> new CompositeThingMetadata(first, second).getRelationMetadata()))
            .expectError(I18nSupportException.class).verify();
        assertEquals(1, new CompositeThingMetadata(first, first).getRelationMetadata("device").size());
    }

    private static RelationMetadata relation(String semantic) {
        RelationMetadata relation = new RelationMetadata();
        relation.setId("target");
        relation.setTargetType("device");
        relation.expand(MetadataSemantics.RELATION_SEMANTIC, semantic);
        return relation;
    }

    @Test
    public void should_read_mutable_model_changes_without_a_stale_cache() {
        SimpleDeviceMetadata first = new SimpleDeviceMetadata();
        SimpleDeviceMetadata second = new SimpleDeviceMetadata();
        CompositeThingMetadata combined = new CompositeThingMetadata(first, second);
        assertTrue(combined.getRelationMetadata().isEmpty());
        second.setRelationMetadata(List.of(relation("about")));
        assertEquals("device", combined.getRelationMetadata().get(0).getTargetType());
        second.setRelationMetadata(List.of(relation("used")));
        assertEquals("used", combined.getRelationMetadata().get(0).getExpands().get("semantic"));
    }

    @Test
    public void should_keep_instance_semantics_independent_of_other_expands_and_json_encoding() {
        SimpleDeviceMetadata instance = new SimpleDeviceMetadata();
        instance.setId("reading-template");
        instance.expand("semanticTypes", List.of("observation", "urn:example:quality"));
        SimpleDeviceMetadata type = new SimpleDeviceMetadata();
        type.expand("semanticTypes", List.of("resource"));
        CompositeThingMetadata combined = new CompositeThingMetadata(instance, type);

        assertEquals(instance.getExpands().get("semanticTypes"), combined.getExpands().get("semanticTypes"));
        type.expand("supportAssert", false);
        type.expand("future", Map.of("revision", 2));
        assertEquals(instance.getExpands().get("semanticTypes"), combined.getExpands().get("semanticTypes"));
        assertEquals(Map.of("revision", 2), combined.getExpands().get("future"));
        assertEquals(List.of("resource"), type.getExpands().get("semanticTypes"));

        String json = combined.toJson().toJSONString();
        assertEquals(json.indexOf("\"semanticTypes\""), json.lastIndexOf("\"semanticTypes\""));
        assertEquals(combined.getExpands(), JSON.parseObject(json).getJSONObject("expands"));
        assertEquals(Collections.singleton(SemanticType.observation), MetadataSemantics.semanticTypes(combined));
    }
}
