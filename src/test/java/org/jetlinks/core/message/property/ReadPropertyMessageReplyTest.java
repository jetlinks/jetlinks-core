package org.jetlinks.core.message.property;

import com.alibaba.fastjson.JSONObject;
import org.jetlinks.core.enums.ErrorCode;
import org.junit.Assert;
import org.junit.Test;

import java.util.Collections;
import java.util.Map;

public class ReadPropertyMessageReplyTest {

    @Test
    public void keepsCompletePropertiesAsDerivedValues() {
        ReadPropertyMessageReply reply = ReadPropertyMessageReply.create()
            .success(Map.of("temp", 25))
            .propertySourceTimes(Map.of("temp", 1234L))
            .propertyStates(Map.of("temp", "good"));

        var json = reply.toJson();
        Assert.assertFalse(json.containsKey("completeProperties"));
        Assert.assertEquals(reply.getProperties(), json.get("properties"));
        Assert.assertEquals(reply.getPropertySourceTimes(), json.get("propertySourceTimes"));
        Assert.assertEquals(reply.getPropertyStates(), json.get("propertyStates"));

        Property property = reply.getCompleteProperties().get(0);
        Assert.assertEquals("temp", property.getId());
        Assert.assertEquals(25, property.getValue());
        Assert.assertEquals(1234L, property.getTimestamp());
        Assert.assertEquals("good", property.getState());
    }

    @Test
    public void testJson(){
        ReadPropertyMessageReply reply=new ReadPropertyMessageReply();

        JSONObject object= JSONObject.parseObject("{\"propertySourceTimes\":{\"test\":123456}}");

        reply.fromJson(object);

        Assert.assertEquals(reply.getPropertySourceTimes().get("test"),Long.valueOf(123456L));

    }
    @Test
    public void test() {
        ReadPropertyMessageReply reply = ReadPropertyMessageReply.create();

        reply.error(ErrorCode.TIME_OUT);
        reply.addHeader("test","test");

        Assert.assertTrue(reply.getHeader("test").isPresent());

        Assert.assertFalse(reply.isSuccess());
        Assert.assertEquals(reply.getCode(), ErrorCode.TIME_OUT.name());
        Assert.assertEquals(reply.getMessage(), ErrorCode.TIME_OUT.getText());

        Assert.assertTrue(reply.getTimestamp() != 0);

        reply.success(Collections.singletonMap("test","1"));

        Assert.assertTrue(reply.isSuccess());
        Assert.assertNotNull(reply.getProperties());
        Assert.assertEquals(reply.getProperties().get("test"),"1");


    }

}