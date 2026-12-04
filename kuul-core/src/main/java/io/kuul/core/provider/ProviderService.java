package io.kuul.core.provider;

/** A named model endpoint. Protocol translation only. */
public interface ProviderService {

    /**
     * Sends one request to the model. Tool calls in the response are returned, never executed.
     *
     * @throws ProviderException on any transport, protocol or model error
     */
    ProviderResponse chat(ProviderRequest request);
}
