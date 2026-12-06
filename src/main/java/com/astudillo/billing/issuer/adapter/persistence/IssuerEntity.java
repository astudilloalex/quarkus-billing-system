package com.astudillo.billing.issuer.adapter.persistence;

import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.shared.domain.RecordStatus;
import com.astudillo.billing.shared.domain.SriEnvironment;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "issuers", schema = "billing")
public class IssuerEntity {
    @Id public UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) public UUID tenantId;
    @Column(name = "tax_id", nullable = false, updatable = false, length = 13) public String taxId;
    @Column(name = "legal_name", nullable = false, length = 300) public String legalName;
    @Column(name = "trade_name", length = 300) public String tradeName;
    @Column(name = "head_office_address", nullable = false) public String headOfficeAddress;
    @Column(name = "accounting_required", nullable = false) public boolean accountingRequired;
    @Column(name = "special_taxpayer_number", length = 20) public String specialTaxpayerNumber;
    @Column(name = "withholding_agent_code", length = 5) public String withholdingAgentCode;
    @Column(name = "isd_withholding_agent", nullable = false) public boolean isdWithholdingAgent;
    @Column(name = "rimpe_taxpayer", nullable = false) public boolean rimpeTaxpayer;
    @Enumerated(EnumType.STRING) @Column(nullable = false) public SriEnvironment environment;
    @Enumerated(EnumType.STRING) @Column(nullable = false) public RecordStatus status;
    @Column(name = "created_at", nullable = false, updatable = false) public Instant createdAt;
    @Column(name = "updated_at", nullable = false) public Instant updatedAt;

    protected IssuerEntity() {}

    IssuerEntity(Issuer issuer) {
        id = issuer.id();
        tenantId = issuer.tenantId();
        taxId = issuer.taxId();
        createdAt = issuer.createdAt();
        apply(issuer);
    }

    void apply(Issuer issuer) {
        legalName = issuer.legalName();
        tradeName = issuer.tradeName();
        headOfficeAddress = issuer.headOfficeAddress();
        accountingRequired = issuer.accountingRequired();
        specialTaxpayerNumber = issuer.specialTaxpayerNumber();
        withholdingAgentCode = issuer.withholdingAgentCode();
        isdWithholdingAgent = issuer.isdWithholdingAgent();
        rimpeTaxpayer = issuer.rimpeTaxpayer();
        environment = issuer.environment();
        status = issuer.status();
        updatedAt = issuer.updatedAt();
    }

    public Issuer toDomain() {
        return new Issuer(id, tenantId, taxId, legalName, tradeName, headOfficeAddress, accountingRequired,
                specialTaxpayerNumber, withholdingAgentCode, rimpeTaxpayer, environment, status, createdAt, updatedAt, isdWithholdingAgent);
    }
}
