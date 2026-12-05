package com.astudillo.billing.webhook.application;

import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.audit.application.AuditService;
import com.astudillo.billing.audit.domain.AuditEvent.*;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.tenant.application.CallerContext;
import com.astudillo.billing.webhook.domain.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.net.URI;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@ApplicationScoped
public class WebhookService {
    public record Created(WebhookSubscription.Metadata subscription,String secret){
        @Override public String toString(){return "Created[REDACTED]";}
    }
    public record Create(String name,String url,List<String> eventTypes,UUID issuerId){}
    public record Patch(Change<List<String>> eventTypes,Change<UUID> issuerId,Change<Boolean> enabled){}
    private final WebhookSubscriptionRepository subscriptions;
    private final WebhookDeliveryRepository deliveries;
    private final WebhookDestinationPolicy destinations;
    private final WebhookSecrets secrets;
    private final IssuerRepository issuers;
    private final TransactionRunner tx;
    private final Clock clock;
    private final AuditService audit;
    public WebhookService(WebhookSubscriptionRepository subscriptions,WebhookDeliveryRepository deliveries,WebhookDestinationPolicy destinations,
            WebhookSecrets secrets,IssuerRepository issuers,TransactionRunner tx,Clock clock,AuditService audit){
        this.subscriptions=subscriptions;this.deliveries=deliveries;this.destinations=destinations;this.secrets=secrets;
        this.issuers=issuers;this.tx=tx;this.clock=clock;this.audit=audit;
    }
    public Uni<Created> create(CallerContext caller,Create input){
        require(caller);
        String name=input.name();
        if(name==null||name.isBlank()||name.codePointCount(0,name.length())>100)throw UseCaseFailure.invalid("name","Provide a name of at most 100 characters.");
        URI url;
        try{url=URI.create(input.url());}catch(Exception failure){throw UseCaseFailure.invalid("url","Use an approved HTTPS destination.");}
        if(!destinations.allowed(url))throw UseCaseFailure.invalid("url","Use an approved HTTPS destination.");
        var types=eventTypes(input.eventTypes());
        var tenant=caller.tenantId();var id=UUID.randomUUID();var now=now();
        return tx.inTransaction(()->issuer(tenant,input.issuerId()).chain(()->{
            var issued=secrets.issue(tenant,id);
            var meta=new WebhookSubscription.Metadata(id,tenant,name,url,types,input.issuerId(),true,now,now);
            return subscriptions.insert(new WebhookSubscription(meta,issued.encrypted()))
                    .chain(value->audit.recorded(caller,Action.WEBHOOK_CREATED,ResourceType.WEBHOOK,id).replaceWith(new Created(value.metadata(),issued.secret())));
        }));
    }
    public Uni<WebhookSubscription.Metadata> get(CallerContext caller,UUID id){
        require(caller);return subscriptions.findSubscription(caller.tenantId(),id).map(found->found.orElseThrow(WebhookService::notFound).metadata());
    }
    public Uni<KeysetPage<WebhookSubscription.Metadata>> list(CallerContext caller,UUID after,int limit){
        require(caller);KeysetPage.validateLimit(limit);
        return subscriptions.list(caller.tenantId(),after,limit+1).map(rows->KeysetPage.from(rows,limit,WebhookSubscription.Metadata::id));
    }
    public Uni<WebhookSubscription.Metadata> patch(CallerContext caller,UUID id,Patch p){
        require(caller);
        return tx.inTransaction(()->subscriptions.lock(caller.tenantId(),id).chain(found->{
            var old=found.orElseThrow(WebhookService::notFound);var m=old.metadata();
            var types=p.eventTypes().supplied()?eventTypes(p.eventTypes().value()):m.eventTypes();
            UUID issuer=p.issuerId().orElse(m.issuerId());Boolean enabled=p.enabled().orElse(m.enabled());
            if(enabled==null)throw UseCaseFailure.invalid("enabled","A boolean is required.");
            if(enabled&&!destinations.allowed(m.url()))throw UseCaseFailure.invalid("url","The destination is no longer approved.");
            if(types.equals(m.eventTypes())&&Objects.equals(issuer,m.issuerId())&&enabled==m.enabled())return Uni.createFrom().item(m);
            return issuer(caller.tenantId(),issuer).chain(()->subscriptions.update(new WebhookSubscription(
                    new WebhookSubscription.Metadata(id,m.tenantId(),m.name(),m.url(),types,issuer,enabled,m.createdAt(),now()),old.secret())))
                    .chain(updated->audit.recorded(caller,m.enabled()&&!enabled?Action.WEBHOOK_DISABLED:Action.WEBHOOK_UPDATED,
                            ResourceType.WEBHOOK,id).replaceWith(updated.metadata()));
        }));
    }
    public Uni<Void> disable(CallerContext caller,UUID id){
        return patch(caller,id,new Patch(Change.absent(),Change.absent(),Change.supplied(false))).replaceWithVoid();
    }
    public Uni<Created> rotate(CallerContext caller,UUID id){
        require(caller);
        return tx.inTransaction(()->subscriptions.lock(caller.tenantId(),id).chain(found->{
            var old=found.orElseThrow(WebhookService::notFound);var m=old.metadata();
            var issued=secrets.issue(m.tenantId(),id);
            var changed=new WebhookSubscription.Metadata(id,m.tenantId(),m.name(),m.url(),m.eventTypes(),m.issuerId(),m.enabled(),m.createdAt(),now());
            return subscriptions.update(new WebhookSubscription(changed,issued.encrypted()))
                    .chain(value->audit.recorded(caller,Action.WEBHOOK_SECRET_ROTATED,ResourceType.WEBHOOK,id).replaceWith(new Created(value.metadata(),issued.secret())));
        }));
    }
    public Uni<KeysetPage<WebhookDelivery.Summary>> deliveries(CallerContext caller,UUID subscription,UUID after,int limit){
        require(caller);KeysetPage.validateLimit(limit);
        return get(caller,subscription).chain(()->deliveries.list(caller.tenantId(),subscription,after,limit+1))
                .map(rows->KeysetPage.from(rows,limit,WebhookDelivery.Summary::id));
    }
    private Uni<Void> issuer(UUID tenant,UUID id){
        if(id==null)return Uni.createFrom().voidItem();
        return issuers.findIssuer(tenant,id).invoke(found->{if(found.isEmpty())throw notFound();}).replaceWithVoid();
    }
    private static List<String> eventTypes(List<String> input){
        if(input==null||input.isEmpty()||input.stream().anyMatch(value->value==null||!WebhookSubscription.EVENT_TYPES.contains(value)))
            throw UseCaseFailure.invalid("eventTypes","Choose one or more supported document event names.");
        return input.stream().distinct().sorted().toList();
    }
    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private static UseCaseFailure notFound(){return new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found.");}
    private static void require(CallerContext caller){
        if(!caller.permits(CallerContext.Permission.CONFIGURE))throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","You do not have permission for this operation.");
    }
}
