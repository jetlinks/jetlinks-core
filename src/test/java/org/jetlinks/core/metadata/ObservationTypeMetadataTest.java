package org.jetlinks.core.metadata;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jetlinks.core.annotation.Observation;
import org.jetlinks.core.command.CommandMetadataResolver;
import org.jetlinks.core.metadata.types.ObjectType;
import org.junit.Test;
import org.springframework.core.ResolvableType;

import java.util.Map;

import static org.junit.Assert.*;

public class ObservationTypeMetadataTest {
    @Test
    public void objectAndFieldObservationsUseTheSameMetadataContract() {
        var output = (ObjectType) CommandMetadataResolver.resolveOutput(ResolvableType.forClass(Snapshot.class));
        assertEquals(Map.of("observedAt", "asOf", "quality", "valid"), output.getExpands().get("presentation"));
        var root = SimplePropertyMetadata.of("$", "Snapshot", output);
        root.setExpands(output.getExpands());
        var row = Map.<String, Object>of("count", 0L, "asOf", 1000L, "valid", false);
        var value = new SemanticRecord.FieldValue(root, "$", row, output, row);
        assertEquals(Long.valueOf(1000), SemanticRecord.observedAt(value));
        assertEquals(Boolean.FALSE, SemanticRecord.quality(value));
        assertEquals("asOf", MetadataSemantics.observation(output.getProperty("count").orElseThrow()).observedAt());
        assertNull(MetadataSemantics.observation(output.getProperty("valid").orElseThrow()).observedAt());
    }

    @Observation(observedAt = "asOf", quality = "valid")
    public static class Snapshot {
        @Schema @Observation(observedAt = "asOf") public long count;
        @Schema public long asOf;
        @Schema public boolean valid;
    }
}
