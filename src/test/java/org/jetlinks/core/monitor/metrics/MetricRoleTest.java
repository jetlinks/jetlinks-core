package org.jetlinks.core.monitor.metrics;

import com.alibaba.fastjson.JSON;
import org.hswebframework.web.exception.I18nSupportException;
import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.metric.Duration;
import org.jetlinks.core.annotation.metric.EwmaRate;
import org.jetlinks.core.annotation.metric.Gauge;
import org.jetlinks.core.annotation.metric.Role;
import org.jetlinks.core.annotation.metric.Timestamp;
import org.jetlinks.core.metadata.types.ObjectType;
import org.junit.Test;
import org.springframework.core.annotation.AliasFor;

import java.lang.annotation.*;
import java.util.Map;

import static java.lang.annotation.ElementType.*;
import static org.junit.Assert.*;

public class MetricRoleTest {
    @Test
    public void rolesAreStringsInTheExistingMetadataAndAbsentUnlessDeclared() {
        var metadata = MetricSet.of(Values.class).getMetadata();
        assertEquals("execution", metric(metadata, "duration").get("role"));
        assertEquals("failure", metric(metadata, "failed").get("role"));
        assertFalse(metric(metadata, "plain").containsKey("role"));
        assertEquals("execution", JSON.parseObject(JSON.toJSONString(metric(metadata, "duration"))).getString("role"));
        assertFalse(metadata.getProperty("failed").orElseThrow().getExpands().containsKey("presentation"));
    }

    @Test
    public void rolesDoNotReplaceValueSemanticsOrRestrictBooleanGauges() throws Throwable {
        var set = MetricSet.of(Values.class);
        assertEquals("duration", metric(set.getMetadata(), "duration").get("semantic"));
        assertEquals("timestamp", metric(set.getMetadata(), "lastFailure").get("semantic"));
        Values value = new Values() {
            public Long getDuration() { return 12L; }
            public Boolean getFailed() { return true; }
            public Long getLastFailure() { return 123L; }
            public Long getPlain() { return 0L; }
        };
        assertEquals(Boolean.TRUE, set.read(value, java.util.List.of("failed")).get("failed").getValue());
    }

    @Test
    public void composedRolesAndAliasesAreInheritedFromThePublicContract() {
        var metadata = MetricSet.of(Inherited.class).getMetadata();
        assertEquals("output", metric(metadata, "output").get("role"));
        assertEquals("execution", metric(metadata, "execution").get("role"));
        assertEquals("rate", metric(metadata, "execution").get("statistic"));
    }

    @Test
    public void childContractsCanAddAnUnspecifiedRole() {
        assertEquals("pending", metric(MetricSet.of(Pending.class).getMetadata(), "plain").get("role"));
        assertFalse(metric(MetricSet.of(Values.class).getMetadata(), "plain").containsKey("role"));
    }

    @Test
    public void communicationContractsUseTheSameRolesWithoutEditorMetadata() {
        var metadata = MetricSet.of(org.jetlinks.core.server.ConnectionMetrics.class).getMetadata();
        assertEquals("input", metric(metadata, "readBytes").get("role"));
        assertEquals("input", metric(metadata, "totalMessages").get("role"));
        assertEquals("output", metric(metadata, "writtenBytes").get("role"));
        assertEquals("pending", metric(metadata, "pendingMessages").get("role"));
    }

    @Test
    public void incompatibleRolesFailIndependentlyOfInterfaceOrder() {
        for (Class<?> type : new Class<?>[]{Conflict.class, ReversedConflict.class, ChangedRole.class}) {
            assertThrows(type.getName(), I18nSupportException.class, () -> MetricSet.of(type));
        }
    }

    private static Map<?, ?> metric(ObjectType metadata, String id) {
        return (Map<?, ?>) metadata.getProperty(id).orElseThrow().getExpands().get("metric");
    }

    public interface Values {
        @Duration @Role(MetricRole.execution) Long getDuration();
        @Gauge @Role(MetricRole.failure) Boolean getFailed();
        @Timestamp @Role(MetricRole.failure) Long getLastFailure();
        @Gauge Long getPlain();
    }

    @Target({METHOD, ANNOTATION_TYPE})
    @Retention(RetentionPolicy.RUNTIME)
    @EwmaRate(value = 60, tickSeconds = 5)
    @Role(MetricRole.output)
    public @interface Throughput {
        @AliasFor(annotation = Role.class, attribute = "value")
        @Attr(key = "role")
        MetricRole role() default MetricRole.output;
    }

    public interface Throughputs {
        @Throughput Double getOutput();
        @Throughput(role = MetricRole.execution) Double getExecution();
    }
    public interface Inherited extends Throughputs { }
    public interface Pending extends Values { @Override @Role(MetricRole.pending) Long getPlain(); }
    public interface Input { @Gauge @Role(MetricRole.input) Long getValue(); }
    public interface Output { @Gauge @Role(MetricRole.output) Long getValue(); }
    public interface Conflict extends Input, Output { }
    public interface ReversedConflict extends Output, Input { }
    public interface ChangedRole extends Input { @Override @Role(MetricRole.output) Long getValue(); }
}
