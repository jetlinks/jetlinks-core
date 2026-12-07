package org.jetlinks.core.principal;

record SimpleAuthenticationPrincipal(Identity identity, Credential credential,
                                     boolean isPlatformCredentialsOnly) implements AuthenticationPrincipal {

    SimpleAuthenticationPrincipal(Identity identity, Credential credential) {
        this(identity, credential, false);
    }
}
