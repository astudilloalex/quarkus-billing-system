package com.astudillo.billing.event.adapter.http;

import com.astudillo.billing.event.application.EventFeedService;
import com.astudillo.billing.event.domain.DocumentEvent;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.subscription.*;
import io.vertx.core.Context;
import io.vertx.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** One bounded page and at most one query per stream. Demand and all mutable
 * poll state are serialized on the request's Vert.x context. No DB session or
 * transaction stays open while waiting for a client or a timer. */
@ApplicationScoped
public class EventStreamPoller {
    public sealed interface Frame permits Event,Heartbeat {}
    public record Event(DocumentEvent value) implements Frame{}
    public record Heartbeat() implements Frame{}

    private final EventFeedService feed;
    private final Vertx vertx;
    private final Clock clock;
    private final int pageSize;
    private final Duration polling,heartbeat;
    private final AtomicInteger active=new AtomicInteger();

    public EventStreamPoller(EventFeedService feed,Vertx vertx,Clock clock,
            @ConfigProperty(name="billing.events.page-size") int pageSize,
            @ConfigProperty(name="billing.events.poll-interval") Duration polling,
            @ConfigProperty(name="billing.events.heartbeat-interval") Duration heartbeat){
        if(pageSize<1||pageSize>100||polling.compareTo(Duration.ofMillis(50))<0||
                polling.compareTo(Duration.ofSeconds(30))>0||heartbeat.compareTo(polling)<0||
                heartbeat.compareTo(Duration.ofMinutes(2))>0)
            throw new IllegalArgumentException("Invalid document event stream settings.");
        this.feed=feed;this.vertx=vertx;this.clock=clock;this.pageSize=pageSize;
        this.polling=polling;this.heartbeat=heartbeat;
    }

    public Multi<Frame> stream(EventFeedService.Start start){
        Context context=Objects.requireNonNull(Vertx.currentContext(),"Reactive request context required.");
        return Multi.createFrom().emitter(emitter->{
            var subscription=new Subscription(start,context,emitter);
            emitter.onTermination(()->context.runOnContext(ignored->subscription.close()));
            emitter.onRequest(ignored->context.runOnContext(v->subscription.pump()));
            context.runOnContext(ignored->subscription.begin());
        },BackPressureStrategy.ERROR);
    }

    /** Non-identifying resource count for controlled cancellation tests. */
    public int activeSubscriptions(){return active.get();}

    private final class Subscription {
        private final EventFeedService.Start start;
        private final Context context;
        private final MultiEmitter<? super Frame> emitter;
        private final ArrayDeque<DocumentEvent> page=new ArrayDeque<>();
        private long position;
        private Instant lastFrame;
        private Long pollTimer,expiryTimer;
        private Cancellable query;
        private boolean begun,closed,fetching;

        Subscription(EventFeedService.Start start,Context context,MultiEmitter<? super Frame> emitter){
            this.start=start;this.context=context;this.emitter=emitter;position=start.position();
        }
        void begin(){
            if(closed||emitter.isCancelled()){close();return;}
            begun=true;active.incrementAndGet();lastFrame=clock.instant();
            armExpiry();pump();
        }
        void armExpiry(){
            if(closed)return;
            if(expired()){finish();return;}
            Instant now=clock.instant();
            Instant nextCheck=now.plusSeconds(60);
            Instant deadline=start.expiresAt().isBefore(nextCheck)?start.expiresAt():nextCheck;
            long millis=Math.max(1,Duration.between(now,deadline).toMillis());
            expiryTimer=vertx.setTimer(millis,ignored->{expiryTimer=null;armExpiry();});
        }
        boolean expired(){return !clock.instant().isBefore(start.expiresAt());}
        void pump(){
            if(!begun||closed)return;
            if(emitter.isCancelled()){close();return;}
            if(expired()){finish();return;}
            if(fetching||pollTimer!=null)return;
            // The HTTP subscriber requests another item only after its previous
            // write completes. Do not load more pages while there is no demand.
            while(emitter.requested()>0&&!page.isEmpty()){
                if(emitter.isCancelled()){close();return;}
                if(expired()){finish();return;}
                DocumentEvent next=page.removeFirst();position=next.position();
                lastFrame=clock.instant();emitter.emit(new Event(next));
            }
            if(emitter.requested()==0)return;
            fetching=true;
            try{
                query=feed.page(start,position,pageSize).subscribe().with(
                        rows->context.runOnContext(ignored->onPage(rows)),
                        failure->context.runOnContext(ignored->finish()));
            }catch(RuntimeException unavailable){finish();}
        }
        void onPage(List<DocumentEvent> rows){
            if(closed)return;
            fetching=false;query=null;
            if(emitter.isCancelled()){close();return;}
            if(expired()){finish();return;}
            if(!rows.isEmpty()){page.addAll(rows);pump();return;}
            // An idle comment carries no event ID or data and does not advance
            // the durable position. Do not send it while replay data is waiting.
            if(emitter.requested()>0&&!clock.instant().isBefore(lastFrame.plus(heartbeat))){
                lastFrame=clock.instant();emitter.emit(new Heartbeat());
            }
            if(emitter.requested()>0)pollTimer=vertx.setTimer(polling.toMillis(),ignored->{pollTimer=null;pump();});
        }
        void finish(){
            if(closed)return;
            emitter.complete();close();
        }
        void close(){
            if(closed)return;
            closed=true;
            if(pollTimer!=null)vertx.cancelTimer(pollTimer);
            if(expiryTimer!=null)vertx.cancelTimer(expiryTimer);
            if(query!=null)query.cancel();
            page.clear();query=null;pollTimer=null;expiryTimer=null;
            if(begun)active.decrementAndGet();
        }
    }
}
