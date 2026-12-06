package com.astudillo.billing.webhook.application;

import com.astudillo.billing.event.domain.DocumentEvent;
import com.astudillo.billing.job.domain.BillingJob;
import com.astudillo.billing.webhook.domain.*;
import io.smallrye.mutiny.Uni;
import java.time.Instant;
import java.util.*;

public interface WebhookDeliveryRepository {
    sealed interface Start permits Send,Skip,Stop,Lost {}
    record Send(WebhookDelivery delivery,WebhookSubscription subscription,DocumentEvent event) implements Start{}
    record Skip() implements Start{}
    record Stop() implements Start{}
    record Lost() implements Start{}
    /** Matching subscriptions and jobs are scheduled inside the event's producing transaction. */
    Uni<Void> schedule(DocumentEvent event,UUID issuer);
    Uni<Start> begin(BillingJob job,Instant at);
    Uni<Boolean> finish(BillingJob job,UUID delivery,Instant at,WebhookDelivery.Outcome outcome,Integer httpCode);
    Uni<List<WebhookDelivery.Summary>> list(UUID tenant,UUID subscription,UUID after,int limit);
}
