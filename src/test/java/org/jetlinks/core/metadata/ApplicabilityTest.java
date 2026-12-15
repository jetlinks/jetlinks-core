package org.jetlinks.core.metadata;

import org.jetlinks.core.annotation.AppliesToBusinessType;
import org.jetlinks.core.annotation.AppliesToProperty;
import org.jetlinks.core.annotation.PropertyReference;
import org.jetlinks.core.utils.MetadataUtils;
import org.junit.Test;
import org.springframework.core.annotation.AliasFor;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class ApplicabilityTest {
    @Retention(RetentionPolicy.RUNTIME)
    @AppliesToBusinessType(value = {"one", "two"}, classificationScheme = "category")
    @AppliesToProperty(property = "region", value = "default")
    @interface Scoped {
        @AliasFor(annotation = AppliesToProperty.class, attribute = "value")
        String[] region() default {"default"};
    }

    @Scoped(region = "west")
    static class Base {
        @PropertyReference(targetType = "project")
        @Scoped(region = "west")
        String project;

        @Scoped(region = "west")
        public void apply() { }
    }

    static class Derived extends Base {
        @Override public void apply() { }
    }

    @AppliesToBusinessType(value = {"a", "b"}, match = AppliesToBusinessType.Match.ALL)
    interface Required { }

    @Test
    public void singleAndMultipleTypesUseTheSameWireValueAndLimits() {
        String id = "x".repeat(Applicability.MAX_TYPE_LENGTH);
        var value = Applicability.businessTypeValue(id, "category");
        assertEquals(Map.of("businessTypeId", id, "classificationScheme", "category"), value);
        assertEquals(value, Applicability.businessTypes(List.of(id), "category", AppliesToBusinessType.Match.ALL)
            .get(0).get("value"));
        assertEquals(Map.of("businessTypeId", id), Applicability.businessTypeValue(id, null));
        assertThrows(IllegalArgumentException.class, () -> Applicability.businessTypeValue(id + "x", null));
        assertThrows(IllegalArgumentException.class, () -> Applicability.businessTypeValue(id, " "));
        assertThrows(IllegalArgumentException.class, () -> Applicability.businessTypes(
            java.util.Collections.nCopies(Applicability.MAX_TERMS + 1, id), null, AppliesToBusinessType.Match.ANY));
    }

    @Test
    public void composedTypesMembersAndInheritedMethodsSharePortableTerms() throws Exception {
        String key = MetadataSemantics.APPLIES_TO_KEY;
        var expected = MetadataUtils.parseExpands(Base.class).get(key);
        var terms = Applicability.from(expected).terms();
        assertEquals(2, terms.size());
        var region = terms.stream().filter(t -> "region".equals(t.get("column"))).findFirst().orElseThrow();
        assertEquals("west", region.get("value"));
        var group = terms.stream().filter(t -> t.containsKey("terms")).findFirst().orElseThrow();
        assertEquals(Applicability.businessTypes(List.of("one", "two"), "category", AppliesToBusinessType.Match.ANY),
            group.get("terms"));
        assertEquals(expected, MetadataUtils.parseExpands(Derived.class).get(key));
        assertEquals(expected, MetadataUtils.parseExpands(Derived.class.getMethod("apply")).get(key));
        var field = MetadataUtils.parseExpands(Base.class.getDeclaredField("project"));
        assertEquals(expected, field.get(key));
        assertTrue(field.containsKey(MetadataSemantics.REFERENCE_KEY));
        assertEquals(expected, MetadataUtils.parseExpands(Base.class.getAnnotations()).get(key));
        assertEquals(expected, MetadataUtils.parseExpands(Base.class, ExpandsMerge.object(Map.of())).get(key));
    }

    @Test
    public void intersectionPreservesOrGroupsAndRoundTripsThroughFunctionMetadata() {
        var scope = Applicability.from(MetadataUtils.parseExpands(Required.class).get(MetadataSemantics.APPLIES_TO_KEY));
        assertEquals(Applicability.businessTypes(List.of("a", "b"), null, AppliesToBusinessType.Match.ALL),
            scope.terms());
        var any = Applicability.from(Map.of("terms",
            Applicability.businessTypes(List.of("a", "c"), null, AppliesToBusinessType.Match.ANY)));
        var model = SimpleFunctionMetadata.of("apply", "Apply", List.of(), null);
        assertTrue(MetadataSemantics.appliesTo(model).isEmpty());
        MetadataSemantics.withAppliesTo(model, any);
        MetadataSemantics.withAppliesTo(model, scope);
        MetadataSemantics.withAppliesTo(model, scope);
        var decoded = new SimpleFunctionMetadata();
        decoded.fromJson(model.toJson());
        var combined = MetadataSemantics.appliesTo(decoded).orElseThrow();
        assertEquals(3, combined.terms().size());
        assertEquals(any.terms(), combined.terms().get(0).get("terms"));
        assertEquals(scope.terms(), combined.terms().subList(1, 3));
        assertThrows(IllegalArgumentException.class, () -> Applicability.from(Map.of("terms", List.of())));
        assertThrows(IllegalArgumentException.class, () -> Applicability.from(Map.of("filter", Map.of("x", 1))));
        assertThrows(UnsupportedOperationException.class, () -> combined.terms().clear());
    }
}
