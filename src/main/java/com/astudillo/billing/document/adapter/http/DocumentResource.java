package com.astudillo.billing.document.adapter.http;

import com.astudillo.billing.artifact.domain.ArtifactKind;
import com.astudillo.billing.document.application.DocumentReadService;
import com.astudillo.billing.document.domain.DocumentSummary;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.util.List;
import java.util.UUID;

@Path("/documents")
@Produces(MediaType.APPLICATION_JSON)
public class DocumentResource {
    public record Page(List<DocumentSummary> items,String nextCursor){}
    private final OidcCaller caller;
    private final DocumentReadService reads;
    public DocumentResource(OidcCaller caller,DocumentReadService reads){this.caller=caller;this.reads=reads;}

    @GET
    public Uni<Page> list(@QueryParam("issuerId") String issuer,@QueryParam("establishmentId") String establishment,
            @QueryParam("emissionPointId") String point,@QueryParam("documentType") String type,@QueryParam("status") String status,
            @QueryParam("accessKey") String accessKey,@QueryParam("issuedFrom") String from,@QueryParam("issuedTo") String to,
            @QueryParam("counterpartyIdentification") String counterparty,@QueryParam("cursor") String cursor,
            @QueryParam("limit") @DefaultValue("20") String limit){
        return caller.require(Permission.READ).chain(context->reads.search(context,DocumentSearchInputs.read(
                issuer,establishment,point,type,status,accessKey,from,to,counterparty,cursor,limit)))
                .map(page->new Page(page.items(),DocumentCursor.encode(page.next())));
    }

    @GET @Path("/{id}")
    public Uni<DocumentDetailView> get(@PathParam("id") String id){
        return caller.require(Permission.READ).chain(context->reads.detail(context,HttpInputs.uuid(id,"id"))).map(DocumentDetailView::from);
    }

    @GET @Path("/{id}/artifacts/{kind}") @Produces(MediaType.WILDCARD)
    public Uni<Response> download(@PathParam("id") String id,@PathParam("kind") String member){
        return caller.require(Permission.READ).chain(context->{
            UUID document=HttpInputs.uuid(id,"id");
            var kind=ArtifactKind.fromWireName(member).orElseThrow(()->new UseCaseFailure(
                    UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found."));
            String filename=document+"-"+kind.wireName()+"."+kind.extension();
            return reads.artifact(context,document,kind).map(artifact->Response.ok(artifact.bytes(),kind.mediaType())
                    .header("Content-Disposition","attachment; filename=\""+filename+"\"")
                    .header("Cache-Control","no-store").build());
        });
    }
}
