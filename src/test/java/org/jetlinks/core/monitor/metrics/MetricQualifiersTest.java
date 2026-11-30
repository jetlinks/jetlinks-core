package org.jetlinks.core.monitor.metrics;

import com.alibaba.fastjson.JSON;
import io.swagger.v3.oas.annotations.media.Schema;
import org.hswebframework.web.exception.I18nSupportException;
import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.Expands;
import org.jetlinks.core.annotation.metric.*;
import org.jetlinks.core.metadata.types.ObjectType;
import org.jetlinks.core.utils.MetadataUtils;
import org.junit.Test;
import org.springframework.core.annotation.AliasFor;
import org.springframework.core.ResolvableType;

import java.lang.annotation.*;
import java.util.Map;

import static java.lang.annotation.ElementType.*;
import static org.junit.Assert.*;

public class MetricQualifiersTest {
    @Test
    public void ordinaryFieldMetadataAlsoCombinesIndependentDeclarations() {
        var metadata = (ObjectType) MetadataUtils.parseType(ResolvableType.forClass(FieldValues.class));
        var metric = metric(metadata, "outputFailures");
        assertEquals("output", metric.get("direction"));
        assertEquals("failure", metric.get("outcome"));
        assertEquals("counter", metric.get("kind"));
        assertEquals("vendor:stage", metric.get("vendorBoundary"));
    }

    public static class FieldValues {
        @Schema @Counter @Direction(MetricDirection.output) @Outcome(MetricOutcome.failure)
        @Expands(key = "metric", value = @Attr(key = "vendorBoundary", value = "vendor:stage"))
        public long outputFailures;
    }

    @Test
    public void outputFailuresKeepBothDimensionsAndStableStringsAcrossJson() {
        var metric = metric(MetricSet.of(Values.class).getMetadata(), "outputFailures");
        assertEquals("output", metric.get("direction"));
        assertEquals("failure", metric.get("outcome"));
        assertEquals("retry", metric.get("attempt"));
        var json = JSON.parseObject(JSON.toJSONString(metric));
        assertEquals("output", json.getString("direction"));
        assertEquals("failure", json.getString("outcome"));
        assertFalse(json.containsKey("role"));
        assertFalse(metric.containsKey("population"));
    }

    @Test
    public void booleanPredicatesAndUnknownValuesKeepTheOriginalReadSemantics() {
        var set = MetricSet.of(Values.class);
        Values value = new Values() {
            public Long getOutputFailures() { return 0L; }
            public Boolean getFailed() { return false; }
            public Long getElapsed() { return null; }
        };
        assertFalse(metric(set.getMetadata(), "failed").containsKey("outcome"));
        var values = set.read(value, null);
        assertTrue(values.get("failed").isAvailable());
        assertEquals(Boolean.FALSE, values.get("failed").getValue());
        assertEquals(0L, values.get("outputFailures").getValue());
        assertNull(values.get("elapsed").getValue());
        assertEquals("duration", metric(set.getMetadata(), "elapsed").get("semantic"));
    }

    @Test
    public void composedAliasesAreInheritedAndOtherDimensionsRemainIndependent() {
        var metadata = MetricSet.of(Inherited.class).getMetadata();
        assertEquals("input", metric(metadata, "input").get("direction"));
        assertEquals("output", metric(metadata, "output").get("direction"));
        assertEquals("execution", metric(metadata, "output").get("activity"));
        assertEquals("rate", metric(metadata, "output").get("statistic"));
        assertEquals("waiting", metric(metadata, "waiting").get("population"));
    }

    @Test
    public void missingDimensionsAreNotDefaultedAndVendorTermsArePreserved() {
        var metadata = MetricSet.of(VendorValues.class).getMetadata();
        var metric = metric(metadata, "custom");
        assertEquals("vendor:accepted", metric.get("disposition"));
        assertEquals("vendor:scope", metric.get("vendorScope"));
        assertFalse(metric.containsKey("direction"));
        assertEquals("vendor:accepted", JSON.parseObject(JSON.toJSONString(metric)).getString("disposition"));
    }

    @Test
    public void conflictingDimensionsAreRejectedAtTheDefinitionBoundary() {
        for (Class<?> type : new Class<?>[]{ChangedDirection.class, ChangedActivity.class, ChangedPopulation.class,
            ChangedOutcome.class, ChangedDisposition.class, ChangedAttempt.class, ChangedReason.class, ChangedResource.class,
            Diamond.class, ReversedDiamond.class}) {
            assertThrows(type.getName(), I18nSupportException.class, () -> MetricSet.of(type));
        }
    }

    @Test
    public void resourceMeaningsDoNotChangeTypesUnitsOrImplyEquations() {
        var metadata = MetricSet.of(Resources.class).getMetadata();
        assertEquals("usage", metric(metadata, "used").get("resourceAspect"));
        assertEquals("capacity", metric(metadata, "total").get("resourceAspect"));
        assertEquals("remaining", metric(metadata, "usable").get("resourceAspect"));
        assertEquals("limit", metric(metadata, "limit").get("resourceAspect"));
        assertEquals("gauge", metric(metadata, "used").get("kind"));
        assertEquals("B", ((org.jetlinks.core.metadata.UnitSupported) metadata.getProperty("used").orElseThrow().getValueType()).getUnit().getId());
    }

    @Test
    public void communicationAndRouteContractsExposeSpecificPopulationsAndOutcomes() {
        var metadata = MetricSet.of(org.jetlinks.core.server.ConnectionMetrics.class).getMetadata();
        assertEquals("output", metric(metadata, "writeErrors").get("direction"));
        assertEquals("failure", metric(metadata, "writeErrors").get("outcome"));
        assertEquals("outstanding", metric(metadata, "pendingMessages").get("population"));
        assertEquals("active", metric(metadata, "activeConnections").get("population"));
        assertEquals("timeout", metric(metadata, "ackTimeouts").get("reason"));
        var routes = MetricSet.of(org.jetlinks.core.topic.TopicRouteTableMetrics.class).getMetadata();
        assertEquals("success", metric(routes, "updateSuccessCount").get("outcome"));
        assertEquals("gauge", metric(routes, "patternGroupCount").get("kind"));
    }

    private static Map<?, ?> metric(ObjectType metadata, String id) {
        return (Map<?, ?>) metadata.getProperty(id).orElseThrow().getExpands().get("metric");
    }

    public interface Values {
        @Counter @Direction(MetricDirection.output) @Outcome(MetricOutcome.failure) @Attempt(MetricAttempt.retry)
        Long getOutputFailures();
        @Gauge @Activity(MetricActivity.execution) Boolean getFailed();
        @Duration @Activity(MetricActivity.execution) Long getElapsed();
    }
    @Target({METHOD, ANNOTATION_TYPE}) @Retention(RetentionPolicy.RUNTIME)
    @EwmaRate(value = 60, tickSeconds = 5) @Direction(MetricDirection.input) @Activity(MetricActivity.execution)
    public @interface Traffic {
        @AliasFor(annotation = Direction.class, attribute = "value") @Attr(key = "direction")
        MetricDirection direction() default MetricDirection.input;
    }
    public interface TrafficValues {
        @Traffic Double getInput();
        @Traffic(direction = MetricDirection.output) Double getOutput();
        @Gauge Long getWaiting();
    }
    public interface Inherited extends TrafficValues { @Override @Population(MetricPopulation.waiting) Long getWaiting(); }
    public interface VendorValues {
        @Gauge @Expands(key = "metric", value = {@Attr(key = "disposition", value = "vendor:accepted"), @Attr(key = "vendorScope", value = "vendor:scope")})
        Long getCustom();
    }
    public interface Resources {
        @Gauge(unit = "B") @ResourceAspect(MetricResourceAspect.usage) Long getUsed();
        @Gauge(unit = "B") @ResourceAspect(MetricResourceAspect.capacity) Long getTotal();
        @Gauge(unit = "B") @ResourceAspect(MetricResourceAspect.remaining) Long getUsable();
        @Gauge(unit = "B") @ResourceAspect(MetricResourceAspect.limit) Long getLimit();
    }
    public interface Qualified {
        @Gauge @Direction(MetricDirection.input) @Activity(MetricActivity.execution) @Population(MetricPopulation.running)
        @Outcome(MetricOutcome.success) @Disposition(MetricDisposition.accepted) @Attempt(MetricAttempt.retry)
        @Reason(MetricReason.timeout) @ResourceAspect(MetricResourceAspect.usage)
        Long getValue();
    }
    public interface ChangedDirection extends Qualified { @Override @Direction(MetricDirection.output) Long getValue(); }
    public interface ChangedActivity extends Qualified { @Override @Expands(key = "metric", value = @Attr(key = "activity", value = "vendor:work")) Long getValue(); }
    public interface ChangedPopulation extends Qualified { @Override @Population(MetricPopulation.waiting) Long getValue(); }
    public interface ChangedOutcome extends Qualified { @Override @Outcome(MetricOutcome.failure) Long getValue(); }
    public interface ChangedDisposition extends Qualified { @Override @Disposition(MetricDisposition.rejected) Long getValue(); }
    public interface ChangedAttempt extends Qualified { @Override @Expands(key = "metric", value = @Attr(key = "attempt", value = "vendor:attempt")) Long getValue(); }
    public interface ChangedReason extends Qualified { @Override @Expands(key = "metric", value = @Attr(key = "reason", value = "vendor:reason")) Long getValue(); }
    public interface ChangedResource extends Qualified { @Override @ResourceAspect(MetricResourceAspect.limit) Long getValue(); }
    public interface OtherDirection { @Gauge @Direction(MetricDirection.output) Long getValue(); }
    public interface Diamond extends Qualified, OtherDirection { }
    public interface ReversedDiamond extends OtherDirection, Qualified { }
}
