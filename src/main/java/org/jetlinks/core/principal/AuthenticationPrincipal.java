package org.jetlinks.core.principal;

/**
 * 待认证主体
 */
public interface AuthenticationPrincipal extends Principal {

    /**
     * Whether this server-configured entry accepts platform credentials only.
     * The default preserves protocol authentication fallback for existing callers.
     * Never derive this constraint from a device-supplied field or credential prefix.
     */
    default boolean isPlatformCredentialsOnly() {
        return false;
    }

    static AuthenticationPrincipal create(Identity identity, Credential credential) {
        return new SimpleAuthenticationPrincipal(identity, credential);
    }

    static AuthenticationPrincipal create(Identity identity, Credential credential, boolean platformCredentialsOnly) {
        return new SimpleAuthenticationPrincipal(identity, credential, platformCredentialsOnly);
    }

    /** Resolves the entry constraint through the existing Principal wrapper contract. */
    static boolean isPlatformCredentialsOnly(Principal principal) {
        return principal != null && principal.isWrapperFor(AuthenticationPrincipal.class)
            && principal.unwrap(AuthenticationPrincipal.class).isPlatformCredentialsOnly();
    }
}
