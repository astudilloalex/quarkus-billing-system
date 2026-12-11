package com.astudillo.billing.issuance.adapter.http;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.shared.domain.DocumentType;
import java.util.UUID;

public record DocumentStatusView(UUID id,DocumentType documentType,DocumentState status,String accessKey) {
    public static DocumentStatusView from(FiscalDocument document){
        return new DocumentStatusView(document.identity().id(),document.identity().series().documentType(),
                document.state(),document.identity().accessKey());
    }
}
