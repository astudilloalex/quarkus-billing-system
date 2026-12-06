package com.astudillo.billing.issuance.adapter.persistence;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.issuance.domain.IssuanceMetadata;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.*;
import com.astudillo.billing.shared.domain.DocumentType;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.*;

@Entity
@Table(schema="billing",name="document_issuance")
public class IssuanceMetadataEntity {
    @Id @Column(name="document_id") UUID documentId;
    @Column(name="tenant_id",updatable=false) UUID tenantId;
    @Column(name="issuer_id",updatable=false) UUID issuerId;
    @Enumerated(EnumType.STRING) @Column(name="document_type",updatable=false) DocumentType documentType;
    @Column(name="certificate_id",updatable=false) UUID certificateId;
    @Column(name="reception_started_at") Instant receptionStartedAt;
    @Column(name="reception_token") UUID receptionToken;
    @Enumerated(EnumType.STRING) Phase phase;
    @Enumerated(EnumType.STRING) @Column(name="review_reason") ReviewReason reviewReason;
    @Column(name="reception_messages") String receptionMessages;
    @Column(name="updated_at") Instant updatedAt;

    public IssuanceMetadataEntity(){}
    IssuanceMetadataEntity(IssuanceMetadata metadata,ObjectMapper mapper){
        documentId=metadata.documentId();tenantId=metadata.tenantId();issuerId=metadata.issuerId();
        documentType=metadata.documentType();certificateId=metadata.certificateId();
        receptionStartedAt=metadata.receptionStartedAt();receptionToken=metadata.receptionToken();
        phase=metadata.phase();reviewReason=metadata.reviewReason();
        receptionMessages=encode(metadata.receptionMessages(),mapper);updatedAt=metadata.updatedAt();
    }
    IssuanceMetadata toDomain(ObjectMapper mapper){
        try {
            List<SriMessage> messages=mapper.readValue(receptionMessages,new TypeReference<List<SriMessage>>(){});
            return new IssuanceMetadata(tenantId,documentId,issuerId,documentType,certificateId,receptionStartedAt,
                    receptionToken,phase,reviewReason,messages,updatedAt);
        } catch(Exception failure){throw new IllegalStateException("Stored reception diagnostics are invalid.");}
    }
    static String encode(List<SriMessage> messages,ObjectMapper mapper){
        try{return mapper.writeValueAsString(messages);}
        catch(Exception invalid){throw new IllegalStateException("Cannot encode reception diagnostics.");}
    }
}
