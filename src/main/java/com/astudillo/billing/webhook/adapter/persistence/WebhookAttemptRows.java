package com.astudillo.billing.webhook.adapter.persistence;

import io.quarkus.hibernate.reactive.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;

@ApplicationScoped
class WebhookAttemptRows implements PanacheRepositoryBase<WebhookAttemptEntity,UUID> {}
