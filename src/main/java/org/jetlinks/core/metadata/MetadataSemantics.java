package org.jetlinks.core.metadata;

import org.jetlinks.core.config.ConfigKey;
import org.jetlinks.core.things.ThingMetadata;
import org.jetlinks.core.metadata.types.ArrayType;
import org.hswebframework.web.exception.I18nSupportException;
import org.jetlinks.core.things.relation.Relation;
import org.jetlinks.core.things.relation.RelationSemantic;
import org.jetlinks.core.metadata.types.DateTimeType;
import org.jetlinks.core.metadata.types.LongType;
import org.jetlinks.core.metadata.types.ObjectType;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.IdentityHashMap;

/**
 * 统一声明和读取模型中的含义说明，例如“这是温度观测”“这个字段是采样时间”。
 * with 方法用于装配可修改模型，validateOutput 核对声明的主体和观测映射；
 * 读取方法返回内置词汇或完整词汇集合，不修改来源模型。
 * 自定义词仍保存在原扩展中；枚举视图为空只表示未识别，不能据此判断来源没有声明。
 * 这里不访问数据库、不执行命令，也不判断用户权限；数据及路径读取使用 SemanticRecord。
 *
 * @since 1.3.3
 * @see org.jetlinks.core.things.ThingMetadata
 */
public final class MetadataSemantics {

    public static final String SEMANTIC_TYPES_KEY = "semanticTypes";
    public static final String SEMANTIC_ID_KEY = "semanticId";
    public static final String PROPERTY_ROLE_KEY = "semanticRole";
    public static final String OPERATION_PROTOCOL_KEY = "operationProtocol";
    public static final String FUNCTION_KIND_KEY = "functionKind";
    public static final String OBJECT_CREATE_KEY = "objectCreate";
    public static final String AUTOMATABLE_KEY = "automatable";
    public static final String EVENT_KIND_KEY = "eventKind";
    public static final String RELATION_SEMANTIC_KEY = "semantic";
    public static final String GRAPH_SUBJECT_KEY = "graphSubject";
    public static final String PRESENTATION_KEY = "presentation";
    public static final String PRIMARY_KEY = "primary";
    public static final String ICON_KEY = "icon";
    public static final String HIDE_WHEN_ZERO_KEY = "hideWhenZero";
    public static final String ATTENTION_KEY = "attention";
    public static final String OBSERVED_AT_KEY = "observedAt";
    public static final String QUALITY_KEY = "quality";
    public static final String APPLIES_TO_KEY = "appliesTo";
    public static final String REFERENCE_KEY = "reference";
    public static final String REFERENCE_TYPE_KEY = "targetType";
    public static final String REFERENCE_RELATION_KEY = "relationId";
    public static final String REFERENCE_REVERSE_KEY = "reverse";
    public static final String REFERENCE_MATCH_CURRENT_KEY = "matchCurrent";
    public static final String REFERENCE_DEFAULT_NAVIGATION_KEY = "defaultNavigation";
    public static final String REFERENCE_LABEL_KEY = "labelProperty";
    public static final String VALIDITY_KEY = "validity";
    public static final String FROM_KEY = "from";
    public static final String TO_KEY = "to";
    public static final String OPEN_END_KEY = "openEnd";
    public static final String VALUE_KIND_KEY = "valueKind";

    public static final ConfigKey<String[]> SEMANTIC_TYPES =
        ConfigKey.of(SEMANTIC_TYPES_KEY, SEMANTIC_TYPES_KEY, String[].class);

    public static final ConfigKey<String> SEMANTIC_ID =
        ConfigKey.of(SEMANTIC_ID_KEY, SEMANTIC_ID_KEY, String.class);

    public static final ConfigKey<String> PROPERTY_ROLE =
        ConfigKey.of(PROPERTY_ROLE_KEY, PROPERTY_ROLE_KEY, String.class);

    public static final ConfigKey<String> FUNCTION_KIND =
        ConfigKey.of(FUNCTION_KIND_KEY, FUNCTION_KIND_KEY, String.class);

    public static final ConfigKey<Boolean> AUTOMATABLE =
        ConfigKey.of(AUTOMATABLE_KEY, AUTOMATABLE_KEY, Boolean.class);

    public static final ConfigKey<String> EVENT_KIND =
        ConfigKey.of(EVENT_KIND_KEY, EVENT_KIND_KEY, String.class);

    public static final ConfigKey<String> RELATION_SEMANTIC =
        ConfigKey.of(RELATION_SEMANTIC_KEY, RELATION_SEMANTIC_KEY, String.class);

    private static final Map<String, ExpandsMerge> mergeRules = new LinkedHashMap<>(Map.of(
        SEMANTIC_TYPES.getKey(), same(SEMANTIC_TYPES.getKey(), ExpandsMerge::unorderedEquals),
        SEMANTIC_ID.getKey(), same(SEMANTIC_ID.getKey(), Objects::deepEquals),
        PROPERTY_ROLE.getKey(), same(PROPERTY_ROLE.getKey(), Objects::deepEquals),
        FUNCTION_KIND.getKey(), same(FUNCTION_KIND.getKey(), Objects::deepEquals),
        AUTOMATABLE_KEY, same(AUTOMATABLE_KEY, Objects::deepEquals),
        EVENT_KIND.getKey(), same(EVENT_KIND.getKey(), Objects::deepEquals),
        RELATION_SEMANTIC.getKey(), same(RELATION_SEMANTIC.getKey(), Objects::deepEquals),
        GRAPH_SUBJECT_KEY, same(GRAPH_SUBJECT_KEY, Objects::deepEquals),
        REFERENCE_KEY, ExpandsMerge.object(Map.of(
            REFERENCE_TYPE_KEY, same(REFERENCE_KEY + "." + REFERENCE_TYPE_KEY, Objects::deepEquals),
            REFERENCE_RELATION_KEY, same(REFERENCE_KEY + "." + REFERENCE_RELATION_KEY, Objects::deepEquals),
            REFERENCE_REVERSE_KEY, same(REFERENCE_KEY + "." + REFERENCE_REVERSE_KEY, Objects::deepEquals),
            REFERENCE_MATCH_CURRENT_KEY, same(REFERENCE_KEY + "." + REFERENCE_MATCH_CURRENT_KEY, Objects::deepEquals),
            REFERENCE_DEFAULT_NAVIGATION_KEY, same(REFERENCE_KEY + "." + REFERENCE_DEFAULT_NAVIGATION_KEY, Objects::deepEquals),
            REFERENCE_LABEL_KEY, same(REFERENCE_KEY + "." + REFERENCE_LABEL_KEY, Objects::deepEquals)
        )),
        PRESENTATION_KEY, ExpandsMerge.object(Map.of(
            PRIMARY_KEY, same(PRESENTATION_KEY + "." + PRIMARY_KEY, Objects::deepEquals),
            ICON_KEY, same(PRESENTATION_KEY + "." + ICON_KEY, Objects::deepEquals),
            HIDE_WHEN_ZERO_KEY, same(PRESENTATION_KEY + "." + HIDE_WHEN_ZERO_KEY, Objects::deepEquals),
            ATTENTION_KEY, same(PRESENTATION_KEY + "." + ATTENTION_KEY, Objects::deepEquals),
            OBSERVED_AT_KEY, same(PRESENTATION_KEY + "." + OBSERVED_AT_KEY, Objects::deepEquals),
            QUALITY_KEY, same(PRESENTATION_KEY + "." + QUALITY_KEY, Objects::deepEquals)
        ))
    ));

    static {
        mergeRules.put(OBJECT_CREATE_KEY, same(OBJECT_CREATE_KEY, Objects::deepEquals));
        mergeRules.put(APPLIES_TO_KEY, ExpandsMerge.declarations(Applicability::describe, Applicability::intersect));
        mergeRules.put(VALUE_KIND_KEY, same(VALUE_KIND_KEY, Objects::deepEquals));
        mergeRules.put(VALIDITY_KEY, ExpandsMerge.object(Map.of(
            FROM_KEY, same(VALIDITY_KEY + "." + FROM_KEY, Objects::deepEquals),
            TO_KEY, same(VALIDITY_KEY + "." + TO_KEY, Objects::deepEquals),
            OPEN_END_KEY, same(VALIDITY_KEY + "." + OPEN_END_KEY, Objects::deepEquals))));
    }

    /**
     * 为原元数据合并入口提供默认规则，例如字段和 getter 声明同一采样时间可以合并，
     * 声明不同采样时间则报冲突。通用入口通过 SPI 加载，调用者无需手动传入这套规则。
     *
     * @since 1.3.3
     * @see ExpandsMergeProvider
     */
    public static final class MergeProvider implements ExpandsMergeProvider {
        @Override
        public Map<String, ExpandsMerge> getRules() {
            Map<String, ExpandsMerge> rules = new LinkedHashMap<>(mergeRules);
            rules.put("metric", ExpandsMerge.object(Map.of()));
            return Collections.unmodifiableMap(rules);
        }
    }

    private static ExpandsMerge same(String key, BiPredicate<Object, Object> equality) {
        return ExpandsMerge.requireEqual(equality, () -> new I18nSupportException.NoStackTrace(
            "error.conflicting_metadata_semantics", key));
    }

    private static final Set<String> EXCLUSIVE_VALUE_KINDS = Set.of("observed", "forecast", "nominal", "setpoint");

    private MetadataSemantics() {
    }

    /** 读取公开的候选条件。是否命中及当前用户能否操作仍由来源判定。 */
    public static Optional<Applicability> appliesTo(Metadata metadata) {
        return metadata.getExpand(APPLIES_TO_KEY).map(Applicability::from);
    }

    /** 为对象、属性或功能追加一项必要条件，不覆盖原有声明。 */
    public static <M extends Metadata> M withAppliesTo(M metadata, Applicability condition) {
        return declare(metadata, APPLIES_TO_KEY, condition.definition());
    }

    /**
     * 为可修改模型声明整体分类，例如动态指标输出同时属于 observation 和 result。
     * 返回原模型便于继续装配；与注解共用默认合并规则，矛盾声明报错，不覆盖已有含义。
     */
    public static <M extends Metadata> M withSemanticTypes(M metadata, SemanticType... types) {
        return declare(metadata, SEMANTIC_TYPES_KEY, Arrays.stream(types).map(Enum::name).toArray(String[]::new));
    }

    /**
     * 引用稳定的领域概念，例如两个来源的温度字段引用同一概念。
     * 不替代字段 ID、角色、单位或读取路径，也不据此判定数据等价；返回原模型。
     */
    public static <M extends Metadata> M withSemanticId(M metadata, String semanticId) {
        return declare(metadata, SEMANTIC_ID_KEY, text(semanticId, SEMANTIC_ID_KEY));
    }

    /** @return 来源声明的领域概念引用；未声明为空，不根据字段名称猜测或访问外部术语服务 */
    public static Optional<String> semanticId(Metadata metadata) {
        return metadata.getExpand(SEMANTIC_ID_KEY).map(value -> text(value, SEMANTIC_ID_KEY));
    }

    /** 声明来源值的性质；不将 forecast、nominal 或自定义词推断为实时可用容量。 */
    public static <M extends Metadata> M withValueKind(M metadata, String kind) {
        return declare(metadata, VALUE_KIND_KEY, text(kind, VALUE_KIND_KEY));
    }

    /** @return 来源完整词汇；未声明为空，不根据 result 角色、字段名或单位猜测 */
    public static Optional<String> valueKind(Metadata metadata) {
        return metadata.getExpand(VALUE_KIND_KEY).map(kind -> text(kind, VALUE_KIND_KEY));
    }

    /**
     * 只判断已知值性质的明确矛盾，不判断结构、概念等价或可用性。
     * calculated 描述加工方式，缺省/开放词不推断互斥；调用方仍需沿原契约校验类型和单位。
     */
    public static boolean valueKindsConflict(String first, String second) {
        return first != null && second != null && !first.equals(second)
            && EXCLUSIVE_VALUE_KINDS.contains(first) && EXCLUSIVE_VALUE_KINDS.contains(second);
    }

    /** 声明原字段/记录的有效期路径；模型装配完成后用 validateOutput 检查路径。 */
    public static <M extends Metadata> M withValidity(M metadata, ValidityMapping mapping) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(FROM_KEY, text(mapping.from(), VALIDITY_KEY + "." + FROM_KEY));
        if (mapping.to() != null && !mapping.to().isEmpty()) values.put(TO_KEY, mapping.to());
        values.put(OPEN_END_KEY, mapping.openEnd());
        return declare(metadata, VALIDITY_KEY, values);
    }

    /** @return 明确声明的有效期；未声明为空，缺少终点不自动表示永久有效 */
    public static Optional<ValidityMapping> validity(Metadata metadata) {
        Object raw = value(metadata.getExpands(), VALIDITY_KEY);
        if (raw == null) return Optional.empty();
        if (!(raw instanceof Map<?, ?> mapping)) throw invalid(VALIDITY_KEY);
        Object openEnd = mapping.get(OPEN_END_KEY);
        if (openEnd != null && !(openEnd instanceof Boolean)) throw invalid(VALIDITY_KEY + "." + OPEN_END_KEY);
        String from = text(mapping.get(FROM_KEY), VALIDITY_KEY + "." + FROM_KEY);
        Object end = mapping.get(TO_KEY);
        String to = end == null || "".equals(end) ? null : text(end, VALIDITY_KEY + "." + TO_KEY);
        if (to == null && !Boolean.TRUE.equals(openEnd)) throw invalid(VALIDITY_KEY + "." + TO_KEY);
        return Optional.of(new ValidityMapping(from, to, Boolean.TRUE.equals(openEnd)));
    }

    /** 声明关系大类，例如告警记录到设备为 about；分类不蕴含传递性或权限继承。 */
    public static RelationMetadata withRelationSemantic(RelationMetadata relation, RelationSemantic semantic) {
        return withRelationSemantic(relation, semantic.name());
    }

    /** 声明来源自己的关系分类；沿用原 semantic 键，未知词保持原样。 */
    public static RelationMetadata withRelationSemantic(RelationMetadata relation, String semantic) {
        return declare(relation, RELATION_SEMANTIC_KEY, text(semantic, RELATION_SEMANTIC_KEY));
    }

    /** 声明事件用途，例如关系解除用 relationLifecycle；不创建订阅或改变投递保证。 */
    public static <M extends Metadata> M withEventKind(M metadata, EventKind kind) {
        return withEventKind(metadata, kind.name());
    }

    /** 声明开放的事件种类；词义由来源维护，沿用默认冲突规则，不覆盖已有声明。 */
    public static <M extends Metadata> M withEventKind(M metadata, String kind) {
        return declare(metadata, EVENT_KIND_KEY, text(kind, EVENT_KIND_KEY));
    }

    /** @return 原事件种类，包括未知词；未声明为空，不从事件 ID 或 Topic 猜测 */
    public static Optional<String> eventKindTerm(Metadata metadata) {
        return metadata.getExpand(EVENT_KIND_KEY).map(kind -> text(kind, EVENT_KIND_KEY));
    }

    /** @return 已识别的事件种类；未知词保留在模型中，不等于事件不可订阅 */
    public static Optional<EventKind> eventKind(Metadata metadata) {
        return eventKindTerm(metadata).flatMap(kind -> parse(EventKind.class, kind));
    }

    /** 为可修改字段声明内置用途，例如动态模型中的计数值标为 result；返回原字段。 */
    public static <P extends PropertyMetadata> P withPropertyRole(P property, PropertySemanticRole role) {
        return withPropertyRole(property, role.name());
    }

    /**
     * 为可修改字段声明开放词汇，例如 domain:position；消费者不认识时仍保留原词和完整值。
     * 调用方负责稳定词义，不能用显示名称代替角色。与内置枚举共用原扩展键和冲突规则。
     */
    public static <P extends PropertyMetadata> P withPropertyRole(P property, String role) {
        return declare(property, PROPERTY_ROLE_KEY, text(role, PROPERTY_ROLE_KEY));
    }

    /**
     * 为动态字段声明对象引用，例如 productId 指向产品的 product 关系；原值类型和字段用途保持不变。
     * 与 PropertyReference 注解使用相同编码及默认合并规则，不解析实例、不校验目标权限。
     */
    public static <P extends PropertyMetadata> P withReference(P property, PropertyReferenceMapping mapping) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(REFERENCE_TYPE_KEY, text(mapping.targetType(), REFERENCE_KEY + "." + REFERENCE_TYPE_KEY));
        values.put(REFERENCE_REVERSE_KEY, mapping.reverse());
        if (mapping.matchCurrent() && (mapping.relationId() == null || mapping.relationId().isBlank())) {
            throw invalid(REFERENCE_KEY + "." + REFERENCE_RELATION_KEY);
        }
        values.put(REFERENCE_MATCH_CURRENT_KEY, mapping.matchCurrent());
        values.put(REFERENCE_DEFAULT_NAVIGATION_KEY, mapping.defaultNavigation());
        if (mapping.relationId() != null && !mapping.relationId().isEmpty()) {
            values.put(REFERENCE_RELATION_KEY, text(mapping.relationId(), REFERENCE_KEY + "." + REFERENCE_RELATION_KEY));
        }
        if (mapping.labelProperty() != null && !mapping.labelProperty().isEmpty()) {
            values.put(REFERENCE_LABEL_KEY, text(mapping.labelProperty(), REFERENCE_KEY + "." + REFERENCE_LABEL_KEY));
        }
        return declare(property, REFERENCE_KEY, values);
    }

    /**
     * @return 字段的对象引用说明；未声明为空，不从 Id 后缀、modelId 角色或字段名称推断。
     * 只检查线缆结构，不加载关系目录；未知扩展仍留在原元数据中。
     */
    public static Optional<PropertyReferenceMapping> reference(PropertyMetadata property) {
        Object declaration = value(property.getExpands(), REFERENCE_KEY);
        if (declaration == null) {
            return Optional.empty();
        }
        if (!(declaration instanceof Map<?, ?> mapping)) {
            throw invalid(REFERENCE_KEY);
        }
        String relation = optionalReferenceText(mapping, REFERENCE_RELATION_KEY);
        boolean matchCurrent = referenceFlag(mapping, REFERENCE_MATCH_CURRENT_KEY);
        if (matchCurrent && relation == null) {
            throw invalid(REFERENCE_KEY + "." + REFERENCE_RELATION_KEY);
        }
        return Optional.of(new PropertyReferenceMapping(
            text(mapping.get(REFERENCE_TYPE_KEY), REFERENCE_KEY + "." + REFERENCE_TYPE_KEY),
            relation,
            referenceFlag(mapping, REFERENCE_REVERSE_KEY),
            optionalReferenceText(mapping, REFERENCE_LABEL_KEY),
            matchCurrent,
            referenceFlag(mapping, REFERENCE_DEFAULT_NAVIGATION_KEY)
        ));
    }

    private static boolean referenceFlag(Map<?, ?> mapping, String key) {
        Object value = mapping.get(key);
        if (value != null && !(value instanceof Boolean)) {
            throw invalid(REFERENCE_KEY + "." + key);
        }
        return Boolean.TRUE.equals(value);
    }

    private static String optionalReferenceText(Map<?, ?> mapping, String key) {
        Object value = mapping.get(key);
        return value == null || "".equals(value) ? null : text(value, REFERENCE_KEY + "." + key);
    }

    /**
     * 为可修改字段声明相对采样时间和质量路径，例如 count 对应 sampledAt 和 valid。
     * 保留原 primary 等展示配置；冲突遵循默认合并规则，模型装配后使用 validateOutput 核对路径。
     */
    public static <P extends PropertyMetadata> P withObservation(P property, ObservationMapping mapping) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (mapping.observedAt() != null && !mapping.observedAt().isEmpty()) values.put(OBSERVED_AT_KEY, mapping.observedAt());
        if (mapping.quality() != null && !mapping.quality().isEmpty()) values.put(QUALITY_KEY, mapping.quality());
        return declare(property, PRESENTATION_KEY, values);
    }

    private static <M extends Metadata> M declare(M metadata, String key, Object value) {
        Map<String, Object> expands = new LinkedHashMap<>();
        if (metadata.getExpands() != null) expands.putAll(metadata.getExpands());
        ExpandsMerges.defaultStrategy().merge(expands, Map.of(key, value));
        metadata.setExpands(expands);
        return metadata;
    }

    /**
     * 读取内置的整体分类，例如设备快照中的 observation 和 result。
     * 来源的自定义分类仍在原模型中；需要完整词汇时使用 semanticTypeTerms。
     *
     * @param metadata 来源模型
     * @return 不可变的已识别分类集合；未声明或只有自定义分类时为空
     */
    public static Set<SemanticType> semanticTypes(Metadata metadata) {
        EnumSet<SemanticType> result = EnumSet.noneOf(SemanticType.class);
        for (String term : semanticTypeTerms(metadata)) {
            parse(SemanticType.class, term).ifPresent(result::add);
        }
        return Collections.unmodifiableSet(result);
    }

    /** @return 去重后按来源顺序排列的完整分类词汇，包括 domain:reading 等自定义词；不修改原模型 */
    public static Set<String> semanticTypeTerms(Metadata metadata) {
        Object value = value(metadata.getExpands(), SEMANTIC_TYPES.getKey());
        if (value == null) {
            return Collections.emptySet();
        }
        Collection<?> terms;
        if (value instanceof String[]) {
            terms = Arrays.asList((String[]) value);
        } else if (value instanceof Collection<?>) {
            terms = (Collection<?>) value;
        } else {
            throw invalid(SEMANTIC_TYPES.getKey());
        }
        Set<String> result = new LinkedHashSet<>();
        for (Object term : terms) {
            result.add(text(term, SEMANTIC_TYPES.getKey()));
        }
        return Collections.unmodifiableSet(result);
    }

    /**
     * @return 已识别的字段角色，现有 value 别名统一为 result；
     * 未声明或自定义词返回空，原声明仍需从模型保留，非字符串等错误形状报错
     */
    public static Optional<PropertySemanticRole> propertyRole(PropertyMetadata property) {
        return propertyRoleTerm(property).flatMap(role -> parse(PropertySemanticRole.class, role))
            .map(role -> role == PropertySemanticRole.value ? PropertySemanticRole.result : role);
    }

    /** @return 原角色词，包括自定义词；空表示没有声明，不能用内置枚举识别结果代替此判断 */
    public static Optional<String> propertyRoleTerm(PropertyMetadata property) {
        return property.getExpand(PROPERTY_ROLE_KEY).map(role -> text(role, PROPERTY_ROLE_KEY));
    }

    /** @return 是否通过 GraphSubject 或 subjectId 声明“这条记录描述谁”；不证明该对象可访问 */
    public static boolean isSubject(PropertyMetadata property) {
        return Boolean.TRUE.equals(value(property.getExpands(), GRAPH_SUBJECT_KEY))
            || propertyRole(property).orElse(null) == PropertySemanticRole.subjectId;
    }

    /**
     * @return 字段声明的时间、质量路径，例如 value 对应 timestamp 和 valid；
     * 未声明的路径为 null，沿用原 presentation 编码，其他展示字段不参与解释
     */
    public static ObservationMapping observation(PropertyMetadata property) {
        Object declaration = value(property.getExpands(), PRESENTATION_KEY);
        if (declaration == null) return new ObservationMapping(null, null);
        if (!(declaration instanceof Map<?, ?> mapping)) throw invalid(property.getId() + "." + PRESENTATION_KEY);
        return new ObservationMapping(path(mapping, OBSERVED_AT_KEY), path(mapping, QUALITY_KEY));
    }

    private static String path(Map<?, ?> mapping, String key) {
        Object value = mapping.get(key);
        return value == null || "".equals(value) ? null : text(value, PRESENTATION_KEY + "." + key);
    }

    /** 对来源正在构造的动作模型设置自动化资格，不修改共享的扩展表。 */
    public static <F extends FunctionMetadata> F withAutomatable(F function, boolean enabled) {
        if (functionKind(function).orElse(null) != FunctionKind.action) {
            throw invalid(AUTOMATABLE_KEY);
        }
        var expands = new LinkedHashMap<String, Object>();
        if (function.getExpands() != null) expands.putAll(function.getExpands());
        expands.put(AUTOMATABLE_KEY, enabled);
        function.setExpands(expands);
        return function;
    }

    /** 仅接受实际动作上的布尔真值。功能分类、权限和回执协议各自独立。 */
    public static boolean isAutomatable(FunctionMetadata function) {
        return enabledAction(function, AUTOMATABLE_KEY);
    }

    /** 动态模型沿用原动作的参数、身份和领域概念。 */
    public static <F extends FunctionMetadata> F withObjectCreate(F function) {
        if (functionKind(function).orElse(null) != FunctionKind.action) throw invalid(OBJECT_CREATE_KEY);
        return declare(function, OBJECT_CREATE_KEY, true);
    }

    public static boolean isObjectCreate(FunctionMetadata function) {
        return enabledAction(function, OBJECT_CREATE_KEY);
    }

    private static boolean enabledAction(FunctionMetadata function, String key) {
        return Boolean.TRUE.equals(value(function.getExpands(), key))
            && functionKind(function).orElse(null) == FunctionKind.action;
    }

    /** 注解和外部模型使用同一约束。 */
    public static void validateFunction(Map<String, Object> expands) {
        boolean action = FunctionKind.action.name().equals(value(expands, FUNCTION_KIND_KEY));
        // FunctionSemantics 在所有功能上都写入默认 automatable=false，创建标志只接受显式声明。
        Object automation = value(expands, AUTOMATABLE_KEY);
        if (automation != null && (!(automation instanceof Boolean) || Boolean.TRUE.equals(automation) && !action)) {
            throw invalid(AUTOMATABLE_KEY);
        }
        Object creation = value(expands, OBJECT_CREATE_KEY);
        if (creation != null && (!action || !Boolean.TRUE.equals(creation))) throw invalid(OBJECT_CREATE_KEY);
    }

    /** @return 命令声明的内置用途，例如读取快照为 query；未声明或自定义用途为空，不能默认允许执行 */
    public static Optional<FunctionKind> functionKind(FunctionMetadata function) {
        return term(function.getExpands(), FUNCTION_KIND.getKey(), FunctionKind.class);
    }

    /** @return 来源声明的内置关系分类，例如告警记录“描述设备”为 about；不根据数据推断关系或因果 */
    public static Optional<RelationSemantic> relationSemantic(Relation relation) {
        return relationSemanticTerm(relation).flatMap(semantic -> parse(RelationSemantic.class, semantic));
    }

    /** @return 原关系分类，包括来源自定义词；浏览方向不改变此分类，缺省保持未知 */
    public static Optional<String> relationSemanticTerm(Relation relation) {
        return Optional.ofNullable(value(relation.getExpands(), RELATION_SEMANTIC_KEY))
            .map(semantic -> text(semantic, RELATION_SEMANTIC_KEY));
    }

    /**
     * 校验传入对象这一层的声明，例如 value 指向的 timestamp 必须存在且声明为 long/date。
     * 同一层允许多个结果字段；两个主体字段、错误的映射路径会报错。自定义角色不因未识别而被拒绝。
     * 本方法不验证实例数据、跨字段业务关系或访问权限，也不递归校验子对象自己的映射。
     *
     * @param output 原输出对象模型，不修改元数据
     */
    public static void validateOutput(ObjectType output) {
        validateValidity(output, output);
        valueKind(output);
        String subject = null;
        for (PropertyMetadata field : output.getProperties()) {
            validateValidity(output, field);
            valueKind(field);
            propertyRole(field);
            Object marker = value(field.getExpands(), GRAPH_SUBJECT_KEY);
            if (marker != null && !(marker instanceof Boolean)) {
                throw invalid(field.getId() + ".graphSubject");
            }
            if (isSubject(field)) {
                if (subject != null) {
                    throw invalid(subject + ", " + field.getId() + ": graphSubject");
                }
                subject = field.getId();
            }
            ObservationMapping mapping = observation(field);
            if (mapping.quality() != null && SemanticRecord.field(output, mapping.quality()) == null) {
                throw invalid(field.getId() + ".presentation.quality: " + mapping.quality());
            }
            if (mapping.observedAt() == null) continue;
            PropertyMetadata target = SemanticRecord.field(output, mapping.observedAt());
            if (target == null || target.getValueType() == null
                || !(DateTimeType.ID.equals(target.getValueType().getId())
                    || LongType.ID.equals(target.getValueType().getId()))) {
                throw invalid(field.getId() + ".presentation.observedAt: " + mapping.observedAt());
            }
        }
    }

    /** 校验作者提交的完整模型；读取历史或权限裁剪后的模型不要调用此入口。 */
    public static void validateModel(ThingMetadata model) {
        validateModel(model, output -> { });
    }

    /** 原语义 owner 可在同一对象作用域补充检查，不注册全局规则或读取实例数据。 */
    public static void validateModel(ThingMetadata model, Consumer<ObjectType> additional) {
        validateModel(model, "", Collections.newSetFromMap(new IdentityHashMap<>()), additional);
    }

    private static void validateModel(ThingMetadata model, String path, Set<Object> visited, Consumer<ObjectType> additional) {
        if (!visited.add(model)) return;
        var properties = new ObjectType();
        properties.setProperties(model.getProperties());
        properties.setExpands(model.getExpands());
        validateType(properties, path + "properties", visited, additional);
        for (var function : model.getFunctions()) {
            validateFunction(function.getExpands());
            var inputs = new ObjectType();
            inputs.setProperties(function.getInputs());
            validateType(inputs, path + "functions." + function.getId() + ".inputs", visited, additional);
            validateType(function.getOutput(), path + "functions." + function.getId() + ".output", visited, additional);
        }
        for (var event : model.getEvents()) {
            validateType(event.getType(), path + "events." + event.getId(), visited, additional);
        }
        for (var module : model.getModules()) validateModel(module, path + "modules." + module.getId() + ".", visited, additional);
    }

    private static void validateType(DataType type, String path, Set<Object> visited, Consumer<ObjectType> additional) {
        if (type == null || !visited.add(type)) return;
        if (type instanceof ArrayType array) {
            validateType(array.getElementType(), path + "[]", visited, additional);
        } else if (type instanceof ObjectType output) {
            try {
                validateOutput(output);
                for (var field : output.getProperties()) {
                    reference(field).ifPresent(reference -> {
                        if (reference.labelProperty() != null && SemanticRecord.field(output, reference.labelProperty()) == null) {
                            throw invalid(field.getId() + ".reference.labelProperty: " + reference.labelProperty());
                        }
                    });
                }
                additional.accept(output);
            } catch (I18nSupportException error) {
                throw invalid(path + ": " + (error.getArgs().length == 0 ? error.getMessage() : error.getArgs()[0]));
            }
            for (var field : output.getProperties()) validateType(field.getValueType(), path + "." + field.getId(), visited, additional);
        }
    }

    private static void validateValidity(ObjectType output, Metadata metadata) {
        validity(metadata).ifPresent(mapping -> {
            validateTimePath(output, mapping.from());
            if (mapping.to() != null) validateTimePath(output, mapping.to());
        });
    }

    private static void validateTimePath(ObjectType output, String path) {
        PropertyMetadata field = SemanticRecord.field(output, path);
        if (field == null || !(field.getValueType() instanceof LongType || field.getValueType() instanceof DateTimeType)) {
            throw invalid(VALIDITY_KEY + "." + path);
        }
    }

    private static Object value(Map<String, Object> expands, String key) {
        return expands == null ? null : expands.get(key);
    }

    private static <E extends Enum<E>> Optional<E> term(Map<String, Object> expands, String key, Class<E> type) {
        Object value = value(expands, key);
        return value == null ? Optional.empty() : parse(type, text(value, key));
    }

    private static String text(Object value, String key) {
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) {
            throw invalid(key);
        }
        return (String) value;
    }

    private static I18nSupportException invalid(String key) {
        return new I18nSupportException.NoStackTrace("error.invalid_metadata_semantics", key);
    }

    // 只索引枚举本身。未知扩展词不进入索引，模型声明仍按调用读取。
    private static final ClassValue<Map<String, Enum<?>>> ENUM_NAMES = new ClassValue<>() {
        @Override
        protected Map<String, Enum<?>> computeValue(Class<?> type) {
            Map<String, Enum<?>> names = new LinkedHashMap<>();
            for (Object constant : type.getEnumConstants()) {
                Enum<?> value = (Enum<?>) constant;
                names.put(value.name(), value);
            }
            return Collections.unmodifiableMap(names);
        }
    };

    private static <E extends Enum<E>> Optional<E> parse(Class<E> type, String term) {
        return Optional.ofNullable(type.cast(ENUM_NAMES.get(type).get(term)));
    }
}
