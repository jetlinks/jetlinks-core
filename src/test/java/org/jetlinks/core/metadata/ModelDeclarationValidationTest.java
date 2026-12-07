package org.jetlinks.core.metadata;

import com.alibaba.fastjson.JSON;
import org.hswebframework.web.exception.I18nSupportException;
import org.jetlinks.core.metadata.types.ObjectType;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ModelDeclarationValidationTest {
    private static SimpleDeviceMetadata model(String json) {
        var model=new SimpleDeviceMetadata();model.fromJson(JSON.parseObject(json));return model;
    }
    @Test void authoringRequiresDeclaredSampleAndValidityPathsButNeverRequiresActualData() {
        var model=model("{properties:[{id:'value',valueType:{type:'double'},expands:{presentation:{observedAt:'at',quality:'valid'}}}]}");
        var error=assertThrows(I18nSupportException.class,()->MetadataSemantics.validateModel(model));
        assertTrue(error.getArgs()[0].toString().contains("properties"));
        model.addProperty(SimplePropertyMetadata.of("at","Time",org.jetlinks.core.metadata.types.LongType.GLOBAL));
        model.addProperty(SimplePropertyMetadata.of("valid","Quality",org.jetlinks.core.metadata.types.BooleanType.GLOBAL));
        model.expand("validity", Map.of("from","at","openEnd",true));
        assertDoesNotThrow(()->MetadataSemantics.validateModel(model));
        model.expand("validity",Map.of("from","at","to","until"));
        assertThrows(I18nSupportException.class,()->MetadataSemantics.validateModel(model));
        model.addProperty(SimplePropertyMetadata.of("until","Until",org.jetlinks.core.metadata.types.LongType.GLOBAL));
        assertDoesNotThrow(()->MetadataSemantics.validateModel(model));
    }
    @Test void nestedArraysInputsOutputsEventsAndModulesKeepTheirOwnScope() {
        for(String json:new String[]{
            "{properties:[{id:'rows',valueType:{type:'array',elementType:{type:'object',properties:[{id:'v',valueType:{type:'double'},expands:{presentation:{observedAt:'missing'}}}]}}}]}",
            "{functions:[{id:'run',inputs:[{id:'v',valueType:{type:'double'},expands:{presentation:{quality:'missing'}}}]}]}",
            "{functions:[{id:'run',output:{type:'object',properties:[{id:'v',valueType:{type:'double'},expands:{presentation:{observedAt:'missing'}}}]}}]}",
            "{events:[{id:'fault',valueType:{type:'object',properties:[{id:'v',valueType:{type:'double'},expands:{presentation:{quality:'missing'}}}]}}]}",
            "{modules:[{id:'sensor',properties:[{id:'v',valueType:{type:'double'},expands:{presentation:{quality:'missing'}}}]}]}"
        }) assertThrows(I18nSupportException.class,()->MetadataSemantics.validateModel(model(json)),json);
        assertDoesNotThrow(()->MetadataSemantics.validateModel(model("{properties:[{id:'custom',valueType:{type:'string'},expands:{valueKind:'domain:future',semanticRole:'domain:purpose'}}]}")));
        assertDoesNotThrow(()->MetadataSemantics.validateModel(model("{}")));
    }
    @Test void valueNatureConflictIsOwnedByTheMetadataContractAndNeverInferredFromUnknownTerms() {
        assertTrue(MetadataSemantics.valueKindsConflict("observed","forecast"));
        assertTrue(MetadataSemantics.valueKindsConflict("nominal","observed"));
        assertTrue(MetadataSemantics.valueKindsConflict("setpoint","observed"));
        assertFalse(MetadataSemantics.valueKindsConflict("observed","observed"));
        assertFalse(MetadataSemantics.valueKindsConflict("observed","calculated"));
        assertFalse(MetadataSemantics.valueKindsConflict("observed","domain:future"));
        assertFalse(MetadataSemantics.valueKindsConflict(null,"forecast"));
    }
    @Test void companionLabelsAreCheckedOnlyForCompleteAuthoredModels() {
        var model=model("{properties:[{id:'device',valueType:{type:'string'},expands:{reference:{targetType:'device',labelProperty:'name'}}}]}");
        assertThrows(I18nSupportException.class,()->MetadataSemantics.validateModel(model));
        var runtime=new ObjectType();runtime.setProperties(model.getProperties());
        assertDoesNotThrow(()->MetadataSemantics.validateOutput(runtime));
        model.addProperty(SimplePropertyMetadata.of("name","Name",org.jetlinks.core.metadata.types.StringType.GLOBAL));
        assertDoesNotThrow(()->MetadataSemantics.validateModel(model));
    }
    @Test void sharedAndRecursiveTypesDoNotCreateUnboundedTraversal() {
        var recursive=new ObjectType();
        recursive.addPropertyMetadata(SimplePropertyMetadata.of("self","Self",recursive));
        var model=new SimpleDeviceMetadata();model.addProperty(SimplePropertyMetadata.of("first","First",recursive));
        model.addProperty(SimplePropertyMetadata.of("second","Second",recursive));
        assertDoesNotThrow(()->MetadataSemantics.validateModel(model));
    }
}
