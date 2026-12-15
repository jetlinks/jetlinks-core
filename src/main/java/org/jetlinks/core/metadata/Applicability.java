package org.jetlinks.core.metadata;

import org.jetlinks.core.annotation.AppliesToBusinessType;
import org.jetlinks.core.annotation.AppliesToProperty;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 对象、属性和功能的适用范围。与在线定义共享有序 terms，默认相交，保留 OR 分组。
 * 只处理可传输的数据和结构，不加载业务类、不执行表达式。具体操作及属性白名单由来源验证。
 */
public final class Applicability {
    public static final String BUSINESS_TYPE = "business-type-membership";
    public static final String BUSINESS_TYPE_ID = "businessTypeId";
    public static final String CLASSIFICATION_SCHEME = "classificationScheme";

    /** 条件树统计分组和叶子，值列表单独计数。与来源解析和筛选编辑器共用边界。 */
    public static final int MAX_TERMS = 32;
    public static final int MAX_VALUES = 128;
    public static final int MAX_TEXT_LENGTH = 256;
    public static final int MAX_TYPE_LENGTH = 128;
    private static final int MAX_DEPTH = 4;

    private final List<Map<String, Object>> terms;

    private Applicability(List<Map<String, Object>> terms) {
        this.terms = terms;
    }

    public List<Map<String, Object>> terms() {
        return terms;
    }

    public Map<String, Object> definition() {
        return Map.of("terms", terms);
    }

    /** 未声明时由调用方省略该键。空条件、未知结构不能当作无条件。 */
    public static Applicability from(Object definition) {
        if (!(definition instanceof Map<?, ?> map) || map.size() != 1) throw invalid();
        return new Applicability(normalize(map.get("terms"), 1, new int[1]));
    }

    static Map<String, Object> describe(Annotation annotation) {
        if (annotation instanceof AppliesToProperty property) {
            String[] values = property.value();
            String op = property.operator();
            if (values.length == 0 || values.length > MAX_VALUES || !Set.of("eq", "in").contains(op)
                || "eq".equals(op) && values.length != 1) throw invalid();
            for (String value : values) text(value, MAX_TEXT_LENGTH);
            return from(Map.of("terms", List.of(Map.of("column", property.property(), "termType", op,
                "value", "in".equals(op) ? List.of(values) : values[0])))).definition();
        }
        if (annotation instanceof AppliesToBusinessType type) {
            var selected = businessTypes(List.of(type.value()),
                type.classificationScheme().isEmpty() ? null : type.classificationScheme(), type.match());
            return Map.of("terms", selected);
        }
        throw invalid();
    }

    /** 缺省体系仅校验业务类型 ID，显式空体系无效。 */
    public static Map<String, Object> businessTypeValue(String id, String scheme) {
        String typeId = text(id, MAX_TYPE_LENGTH);
        return scheme == null ? Map.of(BUSINESS_TYPE_ID, typeId)
            : Map.of(BUSINESS_TYPE_ID, typeId, CLASSIFICATION_SCHEME, text(scheme, MAX_TYPE_LENGTH));
    }

    /** 返回一个分组内部的条件，供注解和查询构造器复用。 */
    public static List<Map<String, Object>> businessTypes(Collection<String> ids, String scheme,
                                                           AppliesToBusinessType.Match match) {
        if (ids.isEmpty() || ids.size() > MAX_TERMS || match == null) throw invalid();
        List<Map<String, Object>> result = new ArrayList<>();
        for (String id : new LinkedHashSet<>(ids)) {
            var value = businessTypeValue(id, scheme);
            String join = !result.isEmpty() && match == AppliesToBusinessType.Match.ANY ? "or" : "and";
            result.add(Map.of("column", "id", "termType", BUSINESS_TYPE, "value", value, "type", join));
        }
        return List.copyOf(result);
    }

    static Object intersect(Object left, Object right) {
        var first = from(left);
        var second = from(right);
        if (first.terms.equals(second.terms)) return first.definition();
        var result = new LinkedHashSet<Map<String, Object>>();
        first.appendTo(result);
        second.appendTo(result);
        return from(Map.of("terms", List.copyOf(result))).definition();
    }

    private void appendTo(Set<Map<String, Object>> target) {
        if (terms.stream().anyMatch(term -> "or".equals(term.get("type")))) {
            target.add(Map.of("type", "and", "terms", terms));
        } else {
            target.addAll(terms);
        }
    }

    private static List<Map<String, Object>> normalize(Object input, int depth, int[] count) {
        if (!(input instanceof List<?> items) || items.isEmpty() || depth > MAX_DEPTH) throw invalid();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> term) || ++count[0] > MAX_TERMS) throw invalid();
            Object join = term.containsKey("type") ? term.get("type") : "and";
            if (!"and".equals(join) && (result.isEmpty() || !"or".equals(join))) throw invalid();
            if (term.containsKey("terms")) {
                if (!Set.of("type", "terms").containsAll(term.keySet())) throw invalid();
                result.add(Map.of("type", join, "terms", normalize(term.get("terms"), depth + 1, count)));
            } else {
                if (!Set.of("type", "column", "termType", "value").containsAll(term.keySet())
                    || !(term.get("column") instanceof String name) || !name.matches("[a-zA-Z_][a-zA-Z0-9_]*")
                    || !(term.get("termType") instanceof String op) || op.isBlank()) throw invalid();
                result.add(Map.of("type", join, "column", name, "termType", op, "value", copy(term.get("value"), 0)));
            }
        }
        return List.copyOf(result);
    }

    private static Object copy(Object value, int depth) {
        if (depth > MAX_DEPTH) throw invalid();
        if (value instanceof String || value instanceof Number || value instanceof Boolean) return value;
        if (value instanceof List<?> values && !values.isEmpty() && values.size() <= MAX_VALUES) {
            return values.stream().map(v -> copy(v, depth + 1)).toList();
        }
        if (value instanceof Map<?, ?> values && !values.isEmpty() && values.size() <= MAX_VALUES) {
            Map<String, Object> result = new LinkedHashMap<>();
            values.forEach((key, v) -> {
                if (!(key instanceof String name)) throw invalid();
                result.put(name, copy(v, depth + 1));
            });
            return Map.copyOf(result);
        }
        throw invalid();
    }

    private static String text(String value, int limit) {
        if (value == null || value.isBlank() || value.length() > limit) throw invalid();
        return value;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid appliesTo declaration");
    }
}
