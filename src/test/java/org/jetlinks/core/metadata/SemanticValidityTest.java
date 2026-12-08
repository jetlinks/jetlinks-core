package org.jetlinks.core.metadata;

import com.alibaba.fastjson.JSON;
import org.hswebframework.web.exception.I18nSupportException;
import org.jetlinks.core.annotation.Validity;
import org.jetlinks.core.annotation.ValueKind;
import org.jetlinks.core.metadata.types.DataTypes;
import org.jetlinks.core.metadata.types.DoubleType;
import org.jetlinks.core.metadata.types.LongType;
import org.jetlinks.core.metadata.types.ObjectType;
import org.jetlinks.core.utils.MetadataUtils;
import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class SemanticValidityTest {
    @Validity(from = "since", to = "until")
    static class Certificate {
        @ValueKind("domain:qualification")
        @Validity(from = "since", to = "until")
        long code;
        long since;
        long until;
    }

    private ObjectType model(boolean openEnd) {
        ObjectType type = new ObjectType();
        type.setProperties(List.of(
            MetadataSemantics.withValidity(SimplePropertyMetadata.of("rating", "", DoubleType.GLOBAL),
                new ValidityMapping("since", "until", openEnd)),
            SimplePropertyMetadata.of("since", "", LongType.GLOBAL),
            SimplePropertyMetadata.of("until", "", LongType.GLOBAL)));
        return type;
    }

    @Test
    public void annotationsAndDynamicDeclarationsHaveTheSameWireContract() throws Exception {
        ObjectType type = model(false);
        type.setExpands(MetadataUtils.parseExpands(Certificate.class));
        var rating = type.getProperty("rating").orElseThrow();
        rating.setExpands(MetadataUtils.parseExpands(Certificate.class.getDeclaredField("code")));
        MetadataSemantics.validateOutput(type);
        ObjectType decoded = (ObjectType) DataTypes.fromJsonNow(JSON.parseObject(type.toJson().toJSONString()));
        assertEquals(new ValidityMapping("since", "until", false), MetadataSemantics.validity(decoded).orElseThrow());
        assertEquals("domain:qualification", MetadataSemantics.valueKind(decoded.getProperty("rating").orElseThrow()).orElseThrow());
        var row = Map.of("rating", 0, "since", 0L, "until", 200L);
        assertEquals(new SemanticRecord.Validity(0, 200L), SemanticRecord.validity(decoded, row));
        assertEquals(SemanticRecord.validity(decoded, row), SemanticRecord.validity(SemanticRecord.value(decoded, row, "rating")));
    }

    @Test
    public void qualificationMustCoverTheEntireRequiredInterval() {
        var validity = SemanticRecord.validity(SemanticRecord.value(model(false),
            Map.of("rating", 1, "since", 100L, "until", 200L), "rating"));
        assertTrue(validity.covers(100, 200));
        assertTrue(validity.covers(150, 200));
        assertFalse(validity.covers(150, 201));
        assertFalse(validity.covers(200, 201));
        assertFalse(validity.covers(99, 150));
        assertFalse(validity.covers(150, 150));
    }

    @Test
    public void missingAndMalformedEndsDoNotBecomePermanentQualifications() {
        var missing = Map.of("rating", 1, "since", 0L);
        assertNull(SemanticRecord.validity(SemanticRecord.value(model(false), missing, "rating")));
        assertNull(SemanticRecord.validity(SemanticRecord.value(model(true), missing, "rating")));
        var open = new HashMap<String, Object>(missing);
        open.put("until", null);
        assertTrue(SemanticRecord.validity(SemanticRecord.value(model(true), open, "rating")).covers(0, 1000));
        for (Object end : List.of("wrong", 0L, -1L, 0.5, Double.NaN)) {
            assertNull(SemanticRecord.validity(SemanticRecord.value(model(true),
                Map.of("rating", 1, "since", 0L, "until", end), "rating")));
        }
        assertNull(SemanticRecord.validity(SemanticRecord.value(model(true), Map.of("rating", 1), "rating")));
    }

    @Test
    public void nestedValuesUseTheirOwnRecordAndDoNotBorrowRootTimes() {
        var outer = new ObjectType().addProperty("certificate", model(false));
        var row = Map.of("certificate", Map.of("rating", 1, "since", 100L, "until", 200L),
            "since", 0L, "until", 1000L);
        assertEquals(new SemanticRecord.Validity(100, 200L),
            SemanticRecord.validity(SemanticRecord.value(outer, row, "certificate.rating")));
        assertNull(SemanticRecord.validity(outer, row));
    }

    @Test
    public void nestedEndPathsDistinguishMissingAndExplicitNullAndAllowDeclaredOpenEndWithoutAPath() {
        var rating = model(true).getProperty("rating").orElseThrow();
        rating.expand("validity", Map.of("from", "since", "to", "window.until", "openEnd", true));
        var type = new ObjectType().addPropertyMetadata(rating).addProperty("since", LongType.GLOBAL)
            .addProperty("window", new ObjectType().addProperty("until", LongType.GLOBAL));
        var window = new HashMap<String, Object>();
        var row = Map.of("rating", 1, "since", 100L, "window", window);
        assertNull(SemanticRecord.validity(SemanticRecord.value(type, row, "rating")));
        window.put("until", null);
        assertEquals(new SemanticRecord.Validity(100, null), SemanticRecord.validity(SemanticRecord.value(type, row, "rating")));
        window.put("until", 200L);
        assertEquals(new SemanticRecord.Validity(100, 200L), SemanticRecord.validity(SemanticRecord.value(type, row, "rating")));
        rating.expand("validity", Map.of("from", "since", "openEnd", true));
        assertEquals(new SemanticRecord.Validity(100, null),
            SemanticRecord.validity(SemanticRecord.value(type, Map.of("rating", 1, "since", 100L), "rating")));
    }

    @Test
    public void invalidModelPathsAndConflictingDeclarationsFailBeforeReadingFacts() {
        var type = model(false);
        var field = type.getProperty("rating").orElseThrow();
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.withValidity(field,
            new ValidityMapping("different", "until", false)))).expectError(I18nSupportException.class).verify();
        MetadataSemantics.validateOutput(type);
        field.expand("validity", Map.of("from", "rating", "to", "until"));
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.validateOutput(type)))
            .expectError(I18nSupportException.class).verify();
        field.expand("validity", Map.of("from", "since"));
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.validateOutput(type)))
            .expectError(I18nSupportException.class).verify();
    }

    @Test
    public void valueKindsDoNotChangeConceptsRolesOrSourceValues() {
        var field = MetadataSemantics.withSemanticId(SimplePropertyMetadata.of("power", "", DoubleType.GLOBAL), "urn:power");
        MetadataSemantics.withValueKind(field, "forecast");
        assertEquals("urn:power", MetadataSemantics.semanticId(field).orElseThrow());
        assertTrue(MetadataSemantics.propertyRole(field).isEmpty());
        StepVerifier.create(Mono.fromRunnable(() -> MetadataSemantics.withValueKind(field, "observed")))
            .expectError(I18nSupportException.class).verify();
        Map<String, Object> row = new HashMap<>(Map.of("power", 0));
        var type = new ObjectType().addPropertyMetadata(field);
        assertEquals(0, SemanticRecord.value(type, row, "power").value());
        assertEquals(Map.of("power", 0), row);
    }
}
