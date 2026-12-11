package com.astudillo.billing.issuance.adapter.persistence;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.issuance.application.IssuanceRepository;
import com.astudillo.billing.issuance.domain.IssuanceMetadata;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.*;
import com.astudillo.billing.shared.domain.DocumentType;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;

@ApplicationScoped
public class PanacheIssuanceRepository implements IssuanceRepository,PanacheRepositoryBase<IssuanceKeyEntity,UUID> {
    private static final String RESERVE="""
        WITH reserved AS (
          INSERT INTO billing.issuance_keys
            (id,tenant_id,issuer_id,document_type,key_sha256,fingerprint_sha256,document_id,created_at)
          VALUES (:id,:tenant,:issuer,:type,:key,:fingerprint,:document,:now)
          ON CONFLICT ON CONSTRAINT uq_issuance_key_scope DO NOTHING RETURNING document_id
        ) SELECT document_id FROM reserved
        """;
    private final IssuanceMetadataRows metadata;
    private final ObjectMapper mapper;
    public PanacheIssuanceRepository(IssuanceMetadataRows metadata,ObjectMapper mapper){this.metadata=metadata;this.mapper=mapper;}

    @Override public Uni<Optional<KeyRecord>> findKey(UUID tenant,UUID issuer,DocumentType type,String keyDigest){
        return Panache.withSession(()->find("tenantId=?1 and issuerId=?2 and documentType=?3 and keySha256=?4",
                tenant,issuer,type,keyDigest).firstResult().map(row->Optional.ofNullable(row).map(IssuanceKeyEntity::toRecord)));
    }

    @Override public Uni<Reservation> reserve(UUID tenant,UUID issuer,DocumentType type,String keyDigest,String fingerprint,
                                               UUID candidate,Instant now){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(noTransaction());
            return session.createNativeQuery(RESERVE,UUID.class).setParameter("id",UUID.randomUUID())
                    .setParameter("tenant",tenant).setParameter("issuer",issuer).setParameter("type",type.name())
                    .setParameter("key",keyDigest).setParameter("fingerprint",fingerprint)
                    .setParameter("document",candidate).setParameter("now",now).getSingleResultOrNull()
                    .chain(inserted->{
                        if(inserted!=null)return Uni.createFrom().item(new Reservation(true,new KeyRecord(inserted,fingerprint)));
                        // A unique conflict waits for the earlier reservation to
                        // commit or roll back. This new statement sees its row.
                        return findKey(tenant,issuer,type,keyDigest).map(found->new Reservation(false,found.orElseThrow(
                                ()->new IllegalStateException("Committed idempotency reservation was not found."))));
                    });
        });
    }

    @Override public Uni<Void> insertMetadata(IssuanceMetadata item){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(noTransaction());
            return metadata.persistAndFlush(new IssuanceMetadataEntity(item,mapper)).replaceWithVoid();
        });
    }

    @Override public Uni<Optional<IssuanceMetadata>> findMetadata(UUID tenant,UUID document){
        return Panache.withSession(()->metadata.find("tenantId=?1 and documentId=?2",tenant,document).firstResult()
                .map(row->Optional.ofNullable(row).map(e->e.toDomain(mapper))));
    }

    @Override public Uni<Optional<IssuanceMetadata>> lockMetadata(UUID tenant,UUID document){
        return locked(tenant,document).map(row->Optional.ofNullable(row).map(e->e.toDomain(mapper)));
    }

    @Override public Uni<Boolean> markReception(UUID tenant,UUID document,UUID token,Instant now){
        if(token==null)return Uni.createFrom().item(false);
        return locked(tenant,document).map(row->{
            if(row==null||row.phase!=Phase.NOT_STARTED||row.receptionToken!=null)return false;
            row.receptionToken=token;row.receptionStartedAt=now;row.phase=Phase.MARKED;row.updatedAt=now;
            return true;
        });
    }

    @Override public Uni<Boolean> recordOutcome(UUID tenant,UUID document,UUID expectedReceptionToken,Phase phase,ReviewReason reason,
                                                 List<SriMessage> messages,Instant now){
        return locked(tenant,document).map(row->{
            if(row==null||!Objects.equals(row.receptionToken,expectedReceptionToken))return false;
            // Final reception facts and local failures are not overwritten by an
            // older uncertain result. Authorization stays a document-state fact.
            boolean valid=expectedReceptionToken==null?
                    row.phase==Phase.NOT_STARTED&&phase==Phase.LOCAL_FAILURE:
                    (row.phase==Phase.MARKED||row.phase==Phase.UNCERTAIN)&&
                            (phase==Phase.RECEIVED||phase==Phase.RETURNED||phase==Phase.UNCERTAIN);
            if(!valid)return false;
            row.phase=phase;row.reviewReason=reason;row.updatedAt=now;
            if(!messages.isEmpty())row.receptionMessages=IssuanceMetadataEntity.encode(messages,mapper);
            return true;
        });
    }

    @Override public Uni<Boolean> prepareRetry(UUID tenant,UUID document,Instant now){
        return locked(tenant,document).map(row->{
            if(row==null||row.receptionStartedAt!=null||row.receptionToken!=null||
                    (row.phase!=Phase.NOT_STARTED&&row.phase!=Phase.LOCAL_FAILURE))return false;
            row.phase=Phase.NOT_STARTED;row.reviewReason=null;row.updatedAt=now;
            return true;
        });
    }

    private Uni<IssuanceMetadataEntity> locked(UUID tenant,UUID document){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(noTransaction());
            return metadata.find("tenantId=?1 and documentId=?2",tenant,document)
                    .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        });
    }
    private static IllegalStateException noTransaction(){return new IllegalStateException("Caller transaction required for issuance mutation.");}
}
