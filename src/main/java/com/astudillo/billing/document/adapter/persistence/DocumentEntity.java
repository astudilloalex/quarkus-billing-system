package com.astudillo.billing.document.adapter.persistence;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.numbering.domain.FiscalSeries;
import com.astudillo.billing.shared.domain.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;

@Entity
@Table(name="fiscal_documents",schema="billing")
public class DocumentEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="issuer_id",updatable=false) public UUID issuerId;
    @Column(name="establishment_id",updatable=false) public UUID establishmentId;
    @Column(name="emission_point_id",updatable=false) public UUID emissionPointId;
    @Column(name="issuer_tax_id",updatable=false) public String issuerTaxId;
    @Column(name="establishment_code",updatable=false) public String establishmentCode;
    @Column(name="emission_point_code",updatable=false) public String emissionPointCode;
    @Enumerated(EnumType.STRING) @Column(name="document_type",updatable=false) public DocumentType documentType;
    @Enumerated(EnumType.STRING) @Column(updatable=false) public SriEnvironment environment;
    @Column(name="issue_date",updatable=false) public LocalDate issueDate;
    @Column(updatable=false) public String sequence;
    @Column(name="access_key",updatable=false) public String accessKey;
    @Column(name="numeric_code",updatable=false) public String numericCode;
    @Column(name="schema_version",updatable=false) public String schemaVersion;
    @Column(name="snapshot",updatable=false) public String snapshotJson;
    @Enumerated(EnumType.STRING) public DocumentState status;
    public long version;
    @Column(name="accepted_at",updatable=false) public Instant acceptedAt;
    @Column(name="updated_at") public Instant updatedAt;
    @Column(name="sri_messages") public String messagesJson;
    @Column(name="authorization_number") public String authorizationNumber;
    @Column(name="authorization_at") public Instant authorizationAt;
    @Column(name="authorization_offset_seconds") public Integer authorizationOffsetSeconds;

    protected DocumentEntity() {}
    DocumentEntity(FiscalDocument document,ObjectMapper mapper) {
        var identity=document.identity(); var s=identity.series();
        id=identity.id();tenantId=s.tenantId();issuerId=s.issuerId();establishmentId=s.establishmentId();emissionPointId=s.emissionPointId();
        issuerTaxId=s.issuerTaxId();establishmentCode=s.establishmentCode();emissionPointCode=s.emissionPointCode();
        documentType=s.documentType();environment=s.environment();issueDate=identity.issueDate();sequence=identity.sequence();
        accessKey=identity.accessKey();numericCode=identity.numericCode();schemaVersion=identity.schemaVersion();
        snapshotJson=DocumentJson.write(mapper,document.snapshot());acceptedAt=document.acceptedAt();apply(document,mapper);
    }

    void apply(FiscalDocument d,ObjectMapper mapper) {
        status=d.state();version=d.version();updatedAt=d.updatedAt();messagesJson=DocumentJson.write(mapper,d.sriMessages());
        if(d.authorization()!=null) {
            authorizationNumber=d.authorization().number();authorizationAt=d.authorization().date().toInstant();
            authorizationOffsetSeconds=d.authorization().date().getOffset().getTotalSeconds();
        } else {authorizationNumber=null;authorizationAt=null;authorizationOffsetSeconds=null;}
    }

    FiscalDocument toDomain(ObjectMapper mapper) {
        var series=new FiscalSeries(tenantId,issuerId,establishmentId,emissionPointId,issuerTaxId,establishmentCode,emissionPointCode,documentType,environment);
        var identity=new DocumentIdentity(id,series,issueDate,sequence,accessKey,numericCode,schemaVersion);
        var auth=authorizationNumber==null?null:new AuthorizationEvidence(authorizationNumber,
                OffsetDateTime.ofInstant(authorizationAt,ZoneOffset.ofTotalSeconds(authorizationOffsetSeconds)));
        return new FiscalDocument(identity,DocumentJson.snapshot(mapper,snapshotJson),status,version,acceptedAt,updatedAt,
                DocumentJson.messages(mapper,messagesJson),auth);
    }
}
