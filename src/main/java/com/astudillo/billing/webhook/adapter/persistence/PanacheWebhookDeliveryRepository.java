package com.astudillo.billing.webhook.adapter.persistence;

import com.astudillo.billing.event.application.DocumentEventRepository;
import com.astudillo.billing.event.domain.DocumentEvent;
import com.astudillo.billing.job.application.JobRepository;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.webhook.application.*;
import com.astudillo.billing.webhook.domain.*;
import com.astudillo.billing.webhook.domain.WebhookDelivery.Outcome;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.*;

@ApplicationScoped
public class PanacheWebhookDeliveryRepository implements WebhookDeliveryRepository,PanacheRepositoryBase<WebhookDeliveryEntity,UUID>{
    private final JobRepository jobs;
    private final DocumentEventRepository events;
    private final WebhookSubscriptionRepository subscriptions;
    private final WebhookAttemptRows attempts;
    public PanacheWebhookDeliveryRepository(JobRepository jobs,DocumentEventRepository events,
            WebhookSubscriptionRepository subscriptions,WebhookAttemptRows attempts){
        this.jobs=jobs;this.events=events;this.subscriptions=subscriptions;this.attempts=attempts;
    }

    @Override public Uni<Void> schedule(DocumentEvent event,UUID issuer){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required."));
            // Use the same tenant serialization lock even if a caller repeats
            // scheduling for an already committed event.
            return session.createNativeQuery("select position from billing.tenant_event_heads where tenant_id=:tenant for update",Long.class)
                    .setParameter("tenant",event.tenantId()).getSingleResult()
                    .chain(ignored->session.createNativeQuery("""
                        select id from billing.webhook_subscriptions
                        where tenant_id=:tenant and enabled and (issuer_id is null or issuer_id=:issuer)
                        and cast(event_types as jsonb) @> jsonb_build_array(cast(:type as text)) order by id
                        """,UUID.class).setParameter("tenant",event.tenantId()).setParameter("issuer",issuer)
                            .setParameter("type",event.type()).getResultList())
                    .chain(ids->{
                        Uni<Void> work=Uni.createFrom().voidItem();
                        for(UUID id:ids)work=work.chain(()->scheduleOne(event,id));
                        return work;
                    });
        });
    }
    private Uni<Void> scheduleOne(DocumentEvent event,UUID subscription){
        return count("tenantId=?1 and subscriptionId=?2 and eventId=?3",event.tenantId(),subscription,event.id()).chain(existing->{
            if(existing>0)return Uni.createFrom().voidItem();
            UUID delivery=UUID.randomUUID();
            return jobs.enqueue(event.tenantId(),event.documentId(),JobKind.WEBHOOK_DELIVERY,delivery.toString(),event.occurredAt())
                    .chain(job->persistAndFlush(new WebhookDeliveryEntity(new WebhookDelivery(delivery,event.tenantId(),subscription,
                            event.id(),job,event.occurredAt())))).replaceWithVoid();
        });
    }

    @Override public Uni<Start> begin(BillingJob job,Instant at){
        return Panache.withTransaction(()->jobs.lockCurrentClaim(job,at).chain(owned->{
            if(!owned)return Uni.createFrom().item(new Lost());
            return find("tenantId=?1 and jobId=?2",job.tenantId(),job.id()).firstResult().chain(row->{
                if(row==null||!row.id.toString().equals(job.businessKey()))return Uni.createFrom().item(new Stop());
                var delivery=row.toDomain();
                return latest(delivery).chain(last->{
                    if(last!=null){
                        if(last.outcome==Outcome.SUCCEEDED||last.outcome==Outcome.DISABLED)return Uni.createFrom().item(new Skip());
                        if(last.outcome==Outcome.TERMINAL||last.outcome==Outcome.LOCAL_FAILURE)return Uni.createFrom().item(new Stop());
                        if(last.attemptNumber>=job.attemptCount())return Uni.createFrom().item(new Lost());
                    }
                    return attempts.update("finishedAt=?1,outcome=?2 where tenantId=?3 and deliveryId=?4 and outcome=?5",
                            at,Outcome.ABANDONED,job.tenantId(),delivery.id(),Outcome.STARTED)
                            .chain(()->subscriptions.findSubscription(job.tenantId(),delivery.subscriptionId()).chain(sub->{
                                if(sub.isEmpty()||!sub.get().metadata().enabled())
                                    return attempts.persistAndFlush(new WebhookAttemptEntity(job.tenantId(),delivery.id(),job.attemptCount(),at,Outcome.DISABLED))
                                            .replaceWith((Start)new Skip());
                                return events.findEvent(job.tenantId(),delivery.eventId()).chain(event->{
                                    if(event.isEmpty()||!event.get().documentId().equals(job.documentId()))return Uni.createFrom().item(new Stop());
                                    return attempts.persistAndFlush(new WebhookAttemptEntity(job.tenantId(),delivery.id(),job.attemptCount(),at,Outcome.STARTED))
                                            .replaceWith((Start)new Send(delivery,sub.get(),event.get()));
                                });
                            }));
                });
            });
        }));
    }
    @Override public Uni<Boolean> finish(BillingJob job,UUID delivery,Instant at,Outcome outcome,Integer code){
        if(outcome==Outcome.STARTED||outcome==Outcome.ABANDONED)return Uni.createFrom().failure(new IllegalArgumentException("Invalid completed attempt."));
        return Panache.withTransaction(()->jobs.lockOwnedClaim(job).chain(owned->{
            if(!owned)return Uni.createFrom().item(false);
            return attempts.update("""
                finishedAt=?1,outcome=?2,httpCode=?3 where tenantId=?4 and deliveryId=?5 and attemptNumber=?6 and outcome=?7
                """,at,outcome,code,job.tenantId(),delivery,job.attemptCount(),Outcome.STARTED).map(n->n==1);
        }));
    }
    private Uni<WebhookAttemptEntity> latest(WebhookDelivery delivery){
        return attempts.find("tenantId=?1 and deliveryId=?2 order by attemptNumber desc",delivery.tenantId(),delivery.id()).firstResult();
    }
    @Override public Uni<List<WebhookDelivery.Summary>> list(UUID tenant,UUID subscription,UUID after,int limit){
        return Panache.withSession(()->(after==null?find("tenantId=?1 and subscriptionId=?2 order by id",tenant,subscription):
                find("tenantId=?1 and subscriptionId=?2 and id>?3 order by id",tenant,subscription,after))
                .page(0,limit).list().chain(rows->{
                    var summaries=new ArrayList<WebhookDelivery.Summary>();Uni<Void> work=Uni.createFrom().voidItem();
                    for(var row:rows){
                        var delivery=row.toDomain();
                        work=work.chain(()->jobs.findJob(tenant,delivery.jobId()).chain(job->{
                            if(job.isEmpty())return Uni.createFrom().failure(new IllegalStateException("Missing delivery job."));
                            return latest(delivery).invoke(last->summaries.add(summary(delivery,job.get(),last))).replaceWithVoid();
                        }));
                    }
                    return work.replaceWith(()->List.copyOf(summaries));
                }));
    }
    private static WebhookDelivery.Summary summary(WebhookDelivery delivery,BillingJob job,WebhookAttemptEntity last){
        String status=job.status().name();
        if(last!=null){
            if(last.outcome==Outcome.DISABLED)status="DISABLED";
            else if(last.outcome==Outcome.SUCCEEDED)status="COMPLETED";
            else if(last.outcome==Outcome.TERMINAL||last.outcome==Outcome.LOCAL_FAILURE)status="FAILED";
        }
        return new WebhookDelivery.Summary(delivery.id(),delivery.eventId(),status,job.attemptCount(),job.failureCount(),
                delivery.createdAt(),job.dueAt(),last==null?null:last.startedAt,last==null?null:last.finishedAt,last==null?null:last.httpCode);
    }
}
