package com.astudillo.billing.document.adapter.persistence;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name="document_counterparties",schema="billing")
public class DocumentCounterpartyEntity {
    @Id UUID id;
    @Column(name="tenant_id",updatable=false) UUID tenantId;
    @Column(name="document_id",updatable=false) UUID documentId;
    @Column(name="identification_number",updatable=false) String identificationNumber;

    protected DocumentCounterpartyEntity(){}
    DocumentCounterpartyEntity(UUID tenant,UUID document,String number){
        id=UUID.randomUUID();tenantId=tenant;documentId=document;identificationNumber=number;
    }
}
