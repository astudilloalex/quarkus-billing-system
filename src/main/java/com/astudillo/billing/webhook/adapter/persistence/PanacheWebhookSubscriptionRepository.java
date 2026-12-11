package com.astudillo.billing.webhook.adapter.persistence;

import com.astudillo.billing.webhook.application.WebhookSubscriptionRepository;
import com.astudillo.billing.webhook.domain.WebhookSubscription;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.util.*;

@ApplicationScoped
public class PanacheWebhookSubscriptionRepository implements WebhookSubscriptionRepository,PanacheRepositoryBase<WebhookSubscriptionEntity,UUID> {
    private final ObjectMapper json;
    public PanacheWebhookSubscriptionRepository(ObjectMapper json){this.json=json;}
    @Override public Uni<WebhookSubscription> insert(WebhookSubscription subscription){
        return Panache.withTransaction(()->persistAndFlush(new WebhookSubscriptionEntity(subscription,json)).replaceWith(subscription));
    }
    @Override public Uni<Optional<WebhookSubscription>> findSubscription(UUID tenant,UUID id){
        return Panache.withSession(()->find("tenantId=?1 and id=?2",tenant,id).firstResult()
                .map(row->Optional.ofNullable(row).map(value->value.toDomain(json))));
    }
    @Override public Uni<Optional<WebhookSubscription>> lock(UUID tenant,UUID id){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required."));
            return find("tenantId=?1 and id=?2",tenant,id).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult()
                    .map(row->Optional.ofNullable(row).map(value->value.toDomain(json)));
        });
    }
    @Override public Uni<WebhookSubscription> update(WebhookSubscription subscription){
        var meta=subscription.metadata();
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required."));
            return find("tenantId=?1 and id=?2",meta.tenantId(),meta.id()).firstResult().invoke(row->{
                if(row==null)throw new IllegalStateException("Webhook subscription disappeared.");
                row.apply(subscription,json);
            }).replaceWith(subscription);
        });
    }
    @Override public Uni<List<WebhookSubscription.Metadata>> list(UUID tenant,UUID after,int limit){
        return Panache.withSession(()->(after==null?find("tenantId=?1 order by id",tenant):
                find("tenantId=?1 and id>?2 order by id",tenant,after)).page(0,limit).list()
                .map(rows->rows.stream().map(row->row.metadata(json)).toList()));
    }
}
