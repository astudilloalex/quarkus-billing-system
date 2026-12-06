package com.astudillo.billing.issuance.adapter.http;

import com.astudillo.billing.fiscal.adapter.http.JsonNumbers;
import com.astudillo.billing.issuance.application.IssuanceService;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.shared.adapter.http.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/** Test-only command mapper; no production issuing route is introduced here. */
@Path("/fixture-issuance")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class FixtureIssuanceResource {
    public static volatile CountDownLatch waiterStarted;
    private final OidcCaller caller;
    private final IssuanceService service;
    public FixtureIssuanceResource(OidcCaller caller,IssuanceService service){this.caller=caller;this.service=service;}

    @POST public Uni<Response> create(JsonNode body,@HeaderParam("Idempotency-Key") String key,@HeaderParam("Prefer") String prefer){
        return caller.require(Permission.COMMAND).chain(context->{
            var input=new JsonFields(body,"issuerId","emissionPointId","issueDate","amount");
            LocalDate date;
            try {date=LocalDate.parse(input.text("issueDate"));}
            catch(Exception invalid){throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,"MALFORMED_REQUEST","issueDate must be an ISO date.");}
            var amount=JsonNumbers.decimal(body.get("amount"),"amount");
            var command=new IssuanceCommand(HttpInputs.uuid(input.text("issuerId"),"issuerId"),
                    HttpInputs.uuid(input.text("emissionPointId"),"emissionPointId"),DocumentType.INVOICE,date,Map.of("amount",amount));
            var wait=IssuanceResponses.waitPreference(prefer);
            var latch=waiterStarted;if(!wait.isZero()&&latch!=null)latch.countDown();
            return service.accept(context,command,key,(cmd,site)->{
                if(amount.signum()<=0)return Uni.createFrom().failure(UseCaseFailure.invalid("amount","A positive amount is required."));
                return Uni.createFrom().item(cmd.businessData());
            },wait).map(IssuanceResponses::accepted);
        });
    }
}
