package com.astudillo.billing.webhook.application;

import com.astudillo.billing.event.domain.DocumentEvent;
import io.smallrye.mutiny.Uni;
import java.net.URI;

public interface WebhookTransport {
    /** No response body is collected or retained. Zero HTTP status denotes a transport failure. */
    record Result(Integer httpCode,boolean retryable){}
    Uni<Result> post(URI url,DocumentEvent event,int attempt,String signature);
}
