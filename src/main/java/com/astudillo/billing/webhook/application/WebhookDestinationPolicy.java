package com.astudillo.billing.webhook.application;

import java.net.URI;

public interface WebhookDestinationPolicy {
    boolean allowed(URI uri);
}
