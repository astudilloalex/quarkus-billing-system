package com.astudillo.billing.numbering.adapter.persistence;

import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.shared.domain.SriEnvironment;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name="fiscal_sequences",schema="billing")
public class SequenceEntity {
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
    @Column(name="last_used") public int lastUsed;
}
