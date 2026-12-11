package com.astudillo.billing.webhook.application;

import com.astudillo.billing.job.application.*;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.webhook.domain.WebhookDelivery.Outcome;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.temporal.ChronoUnit;

@ApplicationScoped
public class WebhookWorker implements JobHandler {
    private final WebhookDeliveryRepository deliveries;
    private final JobRepository jobs;
    private final WebhookSecrets secrets;
    private final WebhookTransport transport;
    private final Clock clock;
    public WebhookWorker(WebhookDeliveryRepository deliveries,JobRepository jobs,WebhookSecrets secrets,WebhookTransport transport,Clock clock){
        this.deliveries=deliveries;this.jobs=jobs;this.secrets=secrets;this.transport=transport;this.clock=clock;
    }
    @Override public JobKind kind(){return JobKind.WEBHOOK_DELIVERY;}
    @Override public Uni<Result> handle(BillingJob job){
        return deliveries.begin(job,clock.instant().truncatedTo(ChronoUnit.MICROS)).chain(start->switch(start){
            case WebhookDeliveryRepository.Skip ignored -> Uni.createFrom().item(new Completed());
            case WebhookDeliveryRepository.Stop ignored -> Uni.createFrom().item(new Failed(FailureCategory.PROTOCOL,false));
            case WebhookDeliveryRepository.Lost ignored -> Uni.createFrom().item(new LostOwnership());
            case WebhookDeliveryRepository.Send send -> send(job,send);
        });
    }
    private Uni<Result> send(BillingJob job,WebhookDeliveryRepository.Send send){
        String signature;
        try{signature=secrets.signature(send.subscription(),send.event().payload());}
        catch(RuntimeException failure){return finish(job,send,Outcome.LOCAL_FAILURE,null,new Failed(FailureCategory.LOCAL_PREPARATION,false));}
        return jobs.isCurrentClaim(job,clock.instant()).chain(current->{
            if(!current)return Uni.createFrom().item(new LostOwnership());
            return transport.post(send.subscription().metadata().url(),send.event(),job.attemptCount(),signature).chain(response->{
                Integer code=response.httpCode();
                if(code!=null&&code>=200&&code<300)return finish(job,send,Outcome.SUCCEEDED,code,new Completed());
                if(response.retryable())return finish(job,send,Outcome.RETRYABLE,code,new Failed(
                        code==null?FailureCategory.TRANSPORT:FailureCategory.PROTOCOL,true));
                return finish(job,send,code==null?Outcome.LOCAL_FAILURE:Outcome.TERMINAL,code,
                        new Failed(FailureCategory.PROTOCOL,false));
            });
        });
    }
    private Uni<Result> finish(BillingJob job,WebhookDeliveryRepository.Send send,Outcome outcome,Integer code,Result result){
        return deliveries.finish(job,send.delivery().id(),clock.instant().truncatedTo(ChronoUnit.MICROS),outcome,code)
                .map(owned->owned?result:new LostOwnership());
    }
}
