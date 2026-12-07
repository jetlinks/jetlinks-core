package org.jetlinks.core.principal;

import com.alibaba.fastjson.JSON;
import org.jetlinks.core.utils.json.ObjectMappers;
import org.junit.Test;

import static org.junit.Assert.*;

public class CredentialSpecTest {

    @Test
    public void oldTokenFactoryAndJsonKeepPasswordUnspecified() {
        CredentialSpec spec = CredentialSpec.of(new CredentialSpec.TokenSpec(ContentFormat.number, 8));
        assertNull(spec.getPassword());
        assertNull(spec.getMode());
        assertEquals(8, spec.getToken().getLength());
        assertNull(CredentialSpec.of(null).getPassword());
        assertFalse(JSON.toJSONString(spec).contains("\"password\""));
        assertFalse(new String(ObjectMappers.toJsonBytes(spec), java.nio.charset.StandardCharsets.UTF_8)
            .contains("\"password\""));

        CredentialSpec decoded = JSON.parseObject("{\"token\":{\"format\":\"number\",\"length\":8}}", CredentialSpec.class);
        assertNull(decoded.getPassword());
        assertEquals(ContentFormat.number, decoded.getToken().getFormat());
        assertEquals(8, decoded.getToken().getLength());
    }

    @Test
    public void passwordCapacitiesRoundTripThroughBothJsonCodecs() {
        CredentialSpec spec = new CredentialSpec();
        spec.setPassword(new CredentialSpec.PasswordSpec(20, 15));
        assertFalse(JSON.toJSONString(spec).contains("\"mode\""));
        assertFalse(new String(ObjectMappers.toJsonBytes(spec), java.nio.charset.StandardCharsets.UTF_8)
            .contains("\"mode\""));
        CredentialSpec fastjson = JSON.parseObject(JSON.toJSONString(spec), CredentialSpec.class);
        CredentialSpec jackson = ObjectMappers.parseJson(ObjectMappers.toJsonBytes(spec), CredentialSpec.class);
        for (CredentialSpec decoded : new CredentialSpec[]{fastjson, jackson}) {
            assertNull(decoded.getToken());
            assertEquals(20, decoded.getPassword().getMaxUsernameLength());
            assertEquals(15, decoded.getPassword().getMaxPasswordLength());
            assertNull(decoded.getMode());
        }
        assertEquals(0, new CredentialSpec.PasswordSpec().getMaxUsernameLength());
        assertEquals(0, new CredentialSpec.PasswordSpec().getMaxPasswordLength());
    }

    @Test
    public void explicitModesRoundTripForBothCredentialTypes() {
        for (CredentialSpec.Mode mode : CredentialSpec.Mode.values()) {
            CredentialSpec spec = new CredentialSpec();
            spec.setPassword(new CredentialSpec.PasswordSpec(20, 20));
            spec.setMode(mode);
            for (int i = 0; i < 2; i++) {
                assertEquals(mode, JSON.parseObject(JSON.toJSONString(spec), CredentialSpec.class).getMode());
                assertEquals(mode, ObjectMappers.parseJson(ObjectMappers.toJsonBytes(spec), CredentialSpec.class).getMode());
                spec.setPassword(null);
                spec.setToken(new CredentialSpec.TokenSpec(ContentFormat.string, 20));
            }
        }
    }
}
