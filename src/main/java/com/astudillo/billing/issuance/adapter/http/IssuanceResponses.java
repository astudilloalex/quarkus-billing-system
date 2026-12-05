package com.astudillo.billing.issuance.adapter.http;

import com.astudillo.billing.issuance.application.IssuanceService;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;

public final class IssuanceResponses {
    private IssuanceResponses(){}
    public static Duration waitPreference(String value){
        return value!=null&&Arrays.stream(value.split(",")).anyMatch(part->part.strip().equalsIgnoreCase("wait=5"))?
                Duration.ofSeconds(5):Duration.ZERO;
    }
    public static Response accepted(IssuanceService.Acceptance acceptance){
        var document=DocumentStatusView.from(acceptance.document());
        var response=Response.status(acceptance.finished()?200:202)
                .location(URI.create("/api/v1/documents/"+document.id())).entity(document);
        if(acceptance.waited())response.header("Preference-Applied","wait=5");
        return response.build();
    }
}
