package com.astudillo.billing.webhook.application;

import com.astudillo.billing.webhook.domain.WebhookSubscription;
import io.smallrye.mutiny.Uni;
import java.util.*;

public interface WebhookSubscriptionRepository {
    Uni<WebhookSubscription> insert(WebhookSubscription subscription);
    Uni<Optional<WebhookSubscription>> findSubscription(UUID tenant,UUID id);
    Uni<Optional<WebhookSubscription>> lock(UUID tenant,UUID id);
    Uni<WebhookSubscription> update(WebhookSubscription replacement);
    Uni<List<WebhookSubscription.Metadata>> list(UUID tenant,UUID after,int limit);
}
