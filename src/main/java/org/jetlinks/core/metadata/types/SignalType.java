package org.jetlinks.core.metadata.types;

import com.alibaba.fastjson.JSONObject;
import lombok.Getter;
import lombok.Setter;
import org.hswebframework.web.i18n.LocaleUtils;
import org.jetlinks.core.metadata.Converter;
import org.jetlinks.core.metadata.ValidateResult;

import java.util.Objects;

/** 单通道信号属性，值为 {@link SignalSummary}。 */
@Getter
@Setter
public class SignalType extends AbstractType<SignalType> implements Converter<SignalSummary> {

    public static final String ID = "signal";

    private String unit;

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getName() {
        return LocaleUtils.resolveMessage("message.metadata.type.signal", LocaleUtils.current(), "信号");
    }

    @Override
    public JSONObject toJson() {
        JSONObject json = super.toJson();
        json.put("unit", unit);
        return json;
    }

    @Override
    public void fromJson(JSONObject json) {
        super.fromJson(json);
        setUnit(Objects.toString(json.get("unit"), null));
    }

    @Override
    public ValidateResult validate(Object value) {
        SignalSummary summary = convert(value);
        return summary == null ? ValidateResult.fail("error.invalid_signal_summary") : ValidateResult.success(summary);
    }

    @Override
    public SignalSummary format(Object value) {
        return convert(value);
    }

    @Override
    public SignalSummary convert(Object value) {
        return SignalSummary.of(value);
    }
}
