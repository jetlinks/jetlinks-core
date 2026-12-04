package org.jetlinks.core.principal;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
public class CredentialSpec {

    // token 凭证描述
    private TokenSpec token;

    /**
     * Optional protocol capacities. Unspecified values use issuer defaults.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private PasswordSpec password;

    /**
     * Explicit issuance mode for this credential type, taking precedence over the issuer default.
     * Existing credentials remain subject to their saved issuance rules.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Mode mode;

    public enum Mode {
        legacy,
        compact
    }


    public static CredentialSpec of(TokenSpec token) {
        CredentialSpec spec = new CredentialSpec();
        spec.token = token;
        return spec;
    }


    @Getter
    @Setter
    @AllArgsConstructor
    @NoArgsConstructor
    public static class TokenSpec{

        // token 格式
        private ContentFormat format;

        // 最大总长度（含格式前缀），0 表示未声明，负数非法
        private int length;

    }

    /**
     * Protocol capacities. The issuer owns algorithms and security floors.
     */
    @Getter
    @Setter
    @AllArgsConstructor
    @NoArgsConstructor
    public static class PasswordSpec {

        /**
         * Maximum total username length, including any format prefix; zero means unspecified.
         */
        private int maxUsernameLength;

        /**
         * Maximum password length; zero means unspecified. Negative capacities are invalid.
         */
        private int maxPasswordLength;

    }


}
