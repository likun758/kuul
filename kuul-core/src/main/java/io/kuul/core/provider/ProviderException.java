package io.kuul.core.provider;

/** Any failure talking to a provider. The ReAct loop turns it into {@code PROVIDER_ERROR}. */
public class ProviderException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String providerName;

    public ProviderException(String providerName, String message, Throwable cause) {
        super("provider '" + providerName + "': " + message, cause);
        this.providerName = providerName;
    }

    public ProviderException(String providerName, String message) {
        this(providerName, message, null);
    }

    public String providerName() {
        return providerName;
    }
}
