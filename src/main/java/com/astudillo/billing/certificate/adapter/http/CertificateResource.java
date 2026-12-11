package com.astudillo.billing.certificate.adapter.http;

import com.astudillo.billing.certificate.application.CertificateService;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.headers.Header;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;
import java.nio.file.Files;
import java.util.List;

@Path("/issuers/{issuerId}/certificates")
@Produces(MediaType.APPLICATION_JSON)
@SecurityRequirement(name="bearerAuth")
public class CertificateResource {
    private final OidcCaller caller;
    private final CertificateService service;
    private final long maximumBytes;

    public CertificateResource(OidcCaller caller, CertificateService service,
                               @ConfigProperty(name="billing.certificate.max-bytes") long maximumBytes) {
        this.caller=caller; this.service=service; this.maximumBytes=maximumBytes;
        if(maximumBytes<1 || maximumBytes>Integer.MAX_VALUE-8192) throw new IllegalStateException("Invalid certificate size limit.");
    }

    @POST
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Operation(summary="Upload and activate a signing certificate",description="Administrator only. PKCS#12 file and password; prior active version retained but deactivated.")
    @APIResponse(responseCode="201",description="Certificate metadata and version Location.",
            content=@Content(schema=@Schema(implementation=CertificateView.class)),
            headers=@Header(name="Location",schema=@Schema(type=SchemaType.STRING,format="uri")))
    @APIResponse(responseCode="400",description="Malformed multipart.")
    @APIResponse(responseCode="413",description="Certificate size limit exceeded.")
    @APIResponse(responseCode="422",description="Unreadable archive/password or unusable signing key.")
    public Uni<Response> upload(@PathParam("issuerId") String issuerId,@RestForm("file") FileUpload file,
                                @RestForm("password") String password,@Context UriInfo uri) {
        return caller.require(Permission.CONFIGURE).chain(c -> {
            var issuer=HttpInputs.uuid(issuerId,"issuerId");
            return service.requireIssuer(c,issuer).chain(ignored -> {
                if(file==null || password==null) throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,
                        "MALFORMED_REQUEST","Multipart file and password are required.");
                if(password.length()>4096) throw UseCaseFailure.invalid("password","Password exceeds the supported size.");
                if(file.size()>maximumBytes) throw tooLarge();
                return VertxContextSupport.executeBlocking(() -> {
                    if(Files.size(file.uploadedFile())>maximumBytes) throw tooLarge();
                    return Files.readAllBytes(file.uploadedFile());
                }).chain(bytes -> service.upload(c,issuer,bytes,password.toCharArray()))
                    .map(meta -> Response.created(uri.getAbsolutePathBuilder().path(meta.id().toString()).build()).entity(CertificateView.from(meta)).build());
            });
        });
    }

    @GET
    public Uni<List<CertificateView>> list(@PathParam("issuerId") String issuer) {
        return caller.require(Permission.CONFIGURE).chain(c -> service.list(c,HttpInputs.uuid(issuer,"issuerId"))).map(items -> items.stream().map(CertificateView::from).toList());
    }

    @GET @Path("/{certificateId}")
    public Uni<CertificateView> get(@PathParam("issuerId") String issuer,@PathParam("certificateId") String id) {
        return caller.require(Permission.CONFIGURE).chain(c -> service.get(c,HttpInputs.uuid(issuer,"issuerId"),HttpInputs.uuid(id,"certificateId"))).map(CertificateView::from);
    }

    @DELETE @Path("/{certificateId}")
    @APIResponse(responseCode="204",description="Version deactivated; metadata retained.")
    public Uni<Response> deactivate(@PathParam("issuerId") String issuer,@PathParam("certificateId") String id) {
        return caller.require(Permission.CONFIGURE).chain(c -> service.deactivate(c,HttpInputs.uuid(issuer,"issuerId"),HttpInputs.uuid(id,"certificateId")))
                .replaceWith(Response.noContent().build());
    }

    private static UseCaseFailure tooLarge() {
        return new UseCaseFailure(UseCaseFailure.Kind.PAYLOAD_TOO_LARGE,"CERTIFICATE_TOO_LARGE","The certificate exceeds the configured size limit.");
    }
}
