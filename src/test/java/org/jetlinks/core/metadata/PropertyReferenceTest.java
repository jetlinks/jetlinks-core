package org.jetlinks.core.metadata;

import com.alibaba.fastjson.JSON;
import org.hswebframework.web.exception.I18nSupportException;
import org.jetlinks.core.annotation.PropertyReference;
import org.jetlinks.core.annotation.SemanticRole;
import org.jetlinks.core.metadata.types.StringType;
import org.jetlinks.core.utils.MetadataUtils;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.Map;

import static org.junit.Assert.*;

public class PropertyReferenceTest {
    static class WorkOrder {
        @PropertyReference(targetType = "project", relationId = "belongsTo", labelProperty = "projectName")
        @SemanticRole(PropertySemanticRole.modelId)
        String projectId;

        @PropertyReference(targetType = "person", reverse = true)
        String reviewer;

        @PropertyReference(targetType = "person", relationId = "leads", reverse = true, matchCurrent = true)
        String lead;

        @PropertyReference(targetType = "area", defaultNavigation = true)
        String resolved;
    }

    @Test
    public void navigationRequiresExplicitBooleanAndSurvivesRoundTrip() throws Exception {
        var original = new PropertyReferenceMapping("area", null);
        var field = SimplePropertyMetadata.of("resolved", "地区", StringType.GLOBAL);
        field.expand(MetadataSemantics.REFERENCE_KEY, Map.of("targetType", "area"));
        assertFalse(MetadataSemantics.reference(field).orElseThrow().defaultNavigation());
        field.expand(MetadataSemantics.REFERENCE_KEY, Map.of("targetType", "area", "defaultNavigation", false));
        assertEquals(original, MetadataSemantics.reference(field).orElseThrow());

        var annotated = SimplePropertyMetadata.of("resolved", "地区", StringType.GLOBAL);
        annotated.setExpands(MetadataUtils.parseExpands(WorkOrder.class.getDeclaredField("resolved")));
        var dynamic = SimplePropertyMetadata.of("resolved", "地区", StringType.GLOBAL);
        MetadataSemantics.withReference(dynamic, original.asDefaultNavigation());
        assertEquals(original.asDefaultNavigation(), MetadataSemantics.reference(annotated).orElseThrow());
        assertEquals(MetadataSemantics.reference(annotated), MetadataSemantics.reference(dynamic));

        field.expand(MetadataSemantics.REFERENCE_KEY, Map.of("targetType", "area", "defaultNavigation", "true"));
        assertThrows(I18nSupportException.class, () -> MetadataSemantics.reference(field));
    }

    @Test
    public void annotationAndDynamicDeclarationsShareEncodingAndPreserveOriginalType() throws Exception {
        var property = SimplePropertyMetadata.of("projectId", "所属项目", StringType.GLOBAL);
        property.setExpands(MetadataUtils.parseExpands(WorkOrder.class.getDeclaredField("projectId")));
        var mapping = new PropertyReferenceMapping("project", "belongsTo", false, "projectName");
        assertEquals(mapping, MetadataSemantics.reference(property).orElseThrow());
        var dynamic = SimplePropertyMetadata.of("projectId", "所属项目", StringType.GLOBAL);
        MetadataSemantics.withReference(dynamic, mapping);
        MetadataSemantics.withPropertyRole(dynamic, PropertySemanticRole.modelId);
        assertEquals(property.getExpands(), dynamic.getExpands());
        var decoded = new SimplePropertyMetadata();
        decoded.fromJson(JSON.parseObject(property.toJson().toJSONString()));
        assertEquals(mapping, MetadataSemantics.reference(decoded).orElseThrow());
        assertEquals(StringType.ID, decoded.getValueType().getId());
        assertEquals(PropertySemanticRole.modelId, MetadataSemantics.propertyRole(decoded).orElseThrow());
        assertEquals("projectId", decoded.getId());
    }

    @Test
    public void onlyExplicitMatchingRequiresAnExistingRelationDeclaration() throws Exception {
        var property = SimplePropertyMetadata.of("lead", "Lead", StringType.GLOBAL);
        property.setExpands(MetadataUtils.parseExpands(WorkOrder.class.getDeclaredField("lead")));
        var mapping = new PropertyReferenceMapping("person", "leads", true, null, true);
        assertTrue(mapping.matchCurrent());
        assertFalse(mapping.defaultNavigation());
        var combined = mapping.asDefaultNavigation();
        assertTrue(combined.matchCurrent());
        assertTrue(combined.defaultNavigation());
        var both = SimplePropertyMetadata.of("lead", "Lead", StringType.GLOBAL);
        MetadataSemantics.withReference(both, combined);
        assertEquals(combined, MetadataSemantics.reference(both).orElseThrow());
        assertEquals(mapping, MetadataSemantics.reference(property).orElseThrow());
        var dynamic = SimplePropertyMetadata.of("lead", "Lead", StringType.GLOBAL);
        MetadataSemantics.withReference(dynamic, mapping);
        assertEquals(property.getExpands(), dynamic.getExpands());
        property.expand("reference", Map.of("targetType", "person", "relationId", "leads"));
        assertFalse(MetadataSemantics.reference(property).orElseThrow().matchCurrent());
        for (Object flag : new Object[]{true, "true"}) {
            property.expand("reference", Map.of("targetType", "person", "matchCurrent", flag));
            assertThrows(I18nSupportException.class, () -> MetadataSemantics.reference(property));
        }
        assertThrows(I18nSupportException.class, () -> MetadataSemantics.withReference(property,
            new PropertyReferenceMapping("person", null, false, null, true)));
    }

    @Test
    public void optionalRelationDoesNotCreateFactsAndUnknownExtensionsSurvive() throws Exception {
        var property = SimplePropertyMetadata.of("reviewer", "审核人", StringType.GLOBAL);
        property.setExpands(MetadataUtils.parseExpands(WorkOrder.class.getDeclaredField("reviewer")));
        assertEquals(new PropertyReferenceMapping("person", null, true, null), MetadataSemantics.reference(property).orElseThrow());
        property.expand(MetadataSemantics.REFERENCE_KEY, Map.of("targetType", "person", "future", "keep"));
        MetadataSemantics.withReference(property, new PropertyReferenceMapping("person", null));
        assertEquals("keep", ((Map<?, ?>) property.getExpand(MetadataSemantics.REFERENCE_KEY).orElseThrow()).get("future"));
        assertFalse(property.getExpands().containsKey("relations"));
    }

    @Test
    public void conflictingTargetsAreRejectedWithoutOverwritingTheDeclaration() {
        var property = SimplePropertyMetadata.of("owner", "负责人", StringType.GLOBAL);
        MetadataSemantics.withReference(property, new PropertyReferenceMapping("person", "owner"));
        assertThrows(I18nSupportException.class, () -> MetadataSemantics.withReference(
            property, new PropertyReferenceMapping("org", "owner")
        ));
        assertEquals("person", MetadataSemantics.reference(property).orElseThrow().targetType());
        property.expand(MetadataSemantics.REFERENCE_KEY, Map.of("targetType", "person", "reverse", "false"));
        assertThrows(I18nSupportException.class, () -> MetadataSemantics.reference(property));
    }

    @Test
    public void mappingsAreSerializableAndNamesNeverImplyReferences() throws Exception {
        var mapping = new PropertyReferenceMapping("project", "belongsTo");
        var bytes = new ByteArrayOutputStream();
        try (var output = new ObjectOutputStream(bytes)) {
            output.writeObject(mapping);
        }
        try (var input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(mapping, input.readObject());
        }
        var property = SimplePropertyMetadata.of("productId", "产品id", StringType.GLOBAL);
        MetadataSemantics.withPropertyRole(property, PropertySemanticRole.identifier);
        assertTrue(MetadataSemantics.reference(property).isEmpty());
        assertEquals(PropertySemanticRole.identifier, MetadataSemantics.propertyRole(property).orElseThrow());
    }
}
