package com.astudillo.billing.event.adapter.persistence;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.event.application.DocumentEventRepository;
import com.astudillo.billing.event.domain.DocumentEvent;
import com.astudillo.billing.webhook.application.WebhookDeliveryRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.*;

@ApplicationScoped
public class PanacheDocumentEventRepository implements DocumentEventRepository,PanacheRepositoryBase<DocumentEventEntity,UUID> {
    private static final String NEXT_POSITION="""
        INSERT INTO billing.tenant_event_heads AS h(tenant_id,position) VALUES (:tenant,1)
        ON CONFLICT (tenant_id) DO UPDATE SET position=h.position+1 RETURNING position
        """;
    private final ObjectMapper json;
    private final WebhookDeliveryRepository deliveries;
    public PanacheDocumentEventRepository(ObjectMapper json,WebhookDeliveryRepository deliveries){this.json=json;this.deliveries=deliveries;}

    @Override public Uni<Void> append(FiscalDocument document,DocumentTransition transition){
        var identity=document.identity();var tenant=identity.series().tenantId();
        if(!tenant.equals(transition.tenantId())||!identity.id().equals(transition.documentId())||
                document.version()!=transition.version()||document.state()!=transition.current())
            return Uni.createFrom().failure(new IllegalArgumentException("Event and transition disagree."));
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required."));
            // The per-tenant head lock is retained until commit. No later
            // committed event can appear ahead of an uncommitted lower cursor.
            return session.createNativeQuery(NEXT_POSITION,Long.class).setParameter("tenant",tenant).getSingleResult()
                    .chain(position->find("tenantId=?1 and id=?2",tenant,transition.id()).firstResult().chain(existing->{
                        if(existing!=null)return Uni.createFrom().voidItem();
                        var type="document."+document.state().name().toLowerCase(Locale.ROOT).replace('_','-');
                        byte[] bytes=payload(transition,type,document);
                        var event=new DocumentEvent(transition.id(),tenant,identity.id(),position,type,transition.occurredAt(),bytes);
                        return persistAndFlush(new DocumentEventEntity(event,document.version()))
                                .chain(()->deliveries.schedule(event,identity.series().issuerId()));
                    }));
        });
    }
    private byte[] payload(DocumentTransition transition,String type,FiscalDocument document){
        var body=new LinkedHashMap<String,Object>();
        body.put("schemaVersion",1);body.put("eventId",transition.id());body.put("type",type);
        body.put("occurredAt",transition.occurredAt().toString());body.put("documentId",transition.documentId());
        body.put("issuerId",document.identity().series().issuerId());body.put("documentType",document.identity().series().documentType().name());
        body.put("status",transition.current().name());
        try{return json.writeValueAsBytes(body);}catch(Exception failure){throw new IllegalStateException("Document event encoding failed.");}
    }
    @Override public Uni<Optional<DocumentEvent>> findEvent(UUID tenant,UUID id){
        return Panache.withSession(()->find("tenantId=?1 and id=?2",tenant,id).firstResult()
                .map(row->Optional.ofNullable(row).map(DocumentEventEntity::toDomain)));
    }
    @Override public Uni<Long> head(UUID tenant){
        return Panache.withSession(()->Panache.getSession().chain(session->session.createNativeQuery(
                "select position from billing.tenant_event_heads where tenant_id=:tenant",Long.class)
                .setParameter("tenant",tenant).getSingleResultOrNull().map(value->value==null?0L:value)));
    }
    @Override public Uni<List<DocumentEvent>> after(UUID tenant,long position,int limit){
        if(position<0||limit<1||limit>100)return Uni.createFrom().failure(new IllegalArgumentException("Invalid event page."));
        return Panache.withSession(()->find("tenantId=?1 and position>?2 order by position",tenant,position)
                .page(0,limit).list().map(rows->rows.stream().map(DocumentEventEntity::toDomain).toList()));
    }
}
