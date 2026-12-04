package org.jetlinks.core.monitor.metrics;

import com.alibaba.fastjson.JSONObject;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jetlinks.core.device.session.*;
import org.jetlinks.core.message.codec.ParserMetrics;
import org.jetlinks.core.message.codec.parser.AbstractMessageParser;
import org.jetlinks.core.metadata.PropertyMetadata;
import org.jetlinks.core.metadata.types.ObjectType;
import org.jetlinks.core.server.ConnectionLifecycle;
import org.jetlinks.core.server.ConnectionMetricsInfo;
import org.jetlinks.core.utils.MetadataUtils;
import org.junit.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.core.ResolvableType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class ObservationMetadataI18nTest {
    private static final List<String> LANGUAGES = List.of("en", "zh", "zh-Hant", "ja", "ko", "de", "fr", "es");

    @Test
    public void everyObservationContractResolvesNamesAndDescriptionsInAllSupportedLanguages() throws Exception {
        var messages = messages();
        Map<String, PropertyMetadata> definitions = new LinkedHashMap<>();
        for (Class<?> type : List.of(ParserMetrics.class, ConnectionMetricsInfo.class, MetricSnapshot.class,
            MetricSnapshot.Value.class, DeviceSessionObservationRequest.class, DeviceSessionReadResult.class,
            DeviceConnectionInfo.class, DeviceSessionInfo.class, ConnectionLifecycle.class)) {
            var owner = ResolvableType.forClass(type);
            for (var field : type.getDeclaredFields()) {
                if (field.isAnnotationPresent(Schema.class)) definitions.put(type.getName() + "." + field.getName(),
                    MetadataUtils.parseProperty(field, ResolvableType.forField(field, owner)));
            }
            for (var method : type.getDeclaredMethods()) {
                if (!method.isAnnotationPresent(Schema.class)
                    || !(method.getName().startsWith("get") || method.getName().startsWith("is"))) continue;
                var property = MetadataUtils.parsePropertyDefinition(owner, method);
                definitions.put(type.getName() + "." + property.getId(), property);
            }
        }
        assertFalse(definitions.isEmpty());
        for (var entry : definitions.entrySet()) {
            var property = entry.getValue();
            String originalName = property.getName();
            String originalDescription = property.getDescription();
            for (String language : LANGUAGES) {
                Locale locale = Locale.forLanguageTag(language);
                assertEquals(entry.getKey() + ":" + language, messages.getMessage(entry.getKey() + ".title", null, locale),
                    MetadataUtils.resolveI18nMessage(locale, property, "name", "missing", messages));
                assertEquals(entry.getKey() + ":" + language, messages.getMessage(entry.getKey(), null, locale),
                    MetadataUtils.resolveI18nMessage(locale, property, "description", "missing", messages));
            }
            assertEquals(originalName, property.getName());
            assertEquals(originalDescription, property.getDescription());
        }
    }

    @Test
    public void serializedParserMetadataKeepsLanguageKeysAndTraditionalChineseRegionFallbacks() {
        var messages = messages();
        var parser = new AbstractMessageParser() {
            @Override protected void handle(io.netty.buffer.ByteBuf data, List<io.netty.buffer.ByteBuf> frames) {
                throw new AssertionError("metadata discovery must not parse input");
            }
        };
        try {
            var snapshot = parser.observation().sample("parser", List.of(), true);
            ObjectType restored = new ObjectType();
            restored.fromJson(new JSONObject(snapshot.metadata()));
            var input = restored.getProperty("inputBytes").orElseThrow();
            assertEquals("Input bytes", MetadataUtils.resolveI18nMessage(Locale.ENGLISH, input, "name", "missing", messages));
            for (String tag : List.of("zh-Hant", "zh-TW", "zh-HK", "zh-Hant-TW", "zh-Hant-HK")) {
                assertEquals(tag, "輸入位元組數", MetadataUtils.resolveI18nMessage(
                    Locale.forLanguageTag(tag), input, "name", "missing", messages));
            }
            assertTrue(input.getExpand(MetadataUtils.I18N_KEYS).isPresent());
            assertTrue(snapshot.values().isEmpty());
        } finally { parser.dispose(); }
    }

    @Test
    public void concurrentLocaleReadsNeverRewriteTheSharedMetricDefinition() throws Exception {
        var messages = messages();
        var definition = MetricSet.of(ParserMetrics.class);
        var input = definition.getMetadata().getProperty("inputBytes").orElseThrow();
        String original = definition.getMetadata().toJson().toJSONString();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var english = pool.submit(() -> {
                for (int i = 0; i < 100; i++) assertEquals("Input bytes",
                    MetadataUtils.resolveI18nMessage(Locale.ENGLISH, input, "name", "missing", messages));
            });
            var chinese = pool.submit(() -> {
                for (int i = 0; i < 100; i++) assertEquals("输入字节数",
                    MetadataUtils.resolveI18nMessage(Locale.CHINESE, input, "name", "missing", messages));
            });
            english.get(10, TimeUnit.SECONDS);
            chinese.get(10, TimeUnit.SECONDS);
        } finally { pool.shutdownNow(); }
        assertSame(definition, MetricSet.of(ParserMetrics.class));
        assertEquals(original, definition.getMetadata().toJson().toJSONString());
    }

    private static ResourceBundleMessageSource messages() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("i18n/jetlinks-core/messages");
        messages.setDefaultEncoding("UTF-8");
        messages.setFallbackToSystemLocale(false);
        return messages;
    }
}
