package com.astudillo.billing.email.adapter.persistence;

import com.astudillo.billing.email.application.EmailDeliveryRepository;
import com.astudillo.billing.email.domain.EmailDelivery;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.util.*;

@ApplicationScoped
public class PanacheEmailDeliveryRepository implements EmailDeliveryRepository,PanacheRepositoryBase<EmailDeliveryEntity,UUID>{
    @Override public Uni<Optional<EmailDelivery>> findDelivery(UUID tenant,UUID document,UUID id){
        return Panache.withSession(()->find("tenantId=?1 and documentId=?2 and id=?3",tenant,document,id).firstResult()
                .map(value->Optional.ofNullable(value).map(EmailDeliveryEntity::toDomain)));
    }
    @Override public Uni<Optional<EmailDelivery>> findByKey(UUID tenant,UUID document,String digest){
        return Panache.withSession(()->find("tenantId=?1 and documentId=?2 and idempotencyHash=?3",tenant,document,digest).firstResult()
                .map(value->Optional.ofNullable(value).map(EmailDeliveryEntity::toDomain)));
    }
    @Override public Uni<Optional<EmailDelivery>> lockForJob(UUID tenant,UUID job){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required."));
            return find("tenantId=?1 and jobId=?2",tenant,job).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult()
                    .map(value->Optional.ofNullable(value).map(EmailDeliveryEntity::toDomain));
        });
    }
    @Override public Uni<EmailDelivery> insert(EmailDelivery delivery){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required."));
            return persistAndFlush(new EmailDeliveryEntity(delivery)).replaceWith(delivery);
        });
    }
    @Override public Uni<EmailDelivery> update(EmailDelivery delivery){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required."));
            return find("tenantId=?1 and documentId=?2 and id=?3",delivery.tenantId(),delivery.documentId(),delivery.id()).firstResult()
                    .invoke(row->{if(row==null)throw new IllegalStateException("Email delivery disappeared.");row.apply(delivery);}).replaceWith(delivery);
        });
    }
}
