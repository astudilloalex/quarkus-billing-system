package com.astudillo.billing.audit.adapter.http;

import com.astudillo.billing.audit.application.*;
import com.astudillo.billing.audit.domain.AuditEvent;
import com.astudillo.billing.document.domain.DocumentState;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@Path("/audit-events")
@Produces(MediaType.APPLICATION_JSON)
public class AuditResource {
    public record View(UUID id,Instant occurredAt,String actor,AuditEvent.Action action,AuditEvent.ResourceType resourceType,
                       UUID resourceId,UUID correlationId,DocumentState previousStatus,DocumentState newStatus){
        static View of(AuditEvent event){return new View(event.id(),event.occurredAt(),event.actor(),event.action(),event.resourceType(),
                event.resourceId(),event.correlationId(),event.previousStatus(),event.newStatus());}
    }
    public record Page(List<View> items,String nextCursor){}
    private final OidcCaller caller;private final AuditService audit;
    public AuditResource(OidcCaller caller,AuditService audit){this.caller=caller;this.audit=audit;}
    @GET
    public Uni<Page> list(@QueryParam("action") String action,@QueryParam("resourceType") String type,@QueryParam("resourceId") String resource,
            @QueryParam("from") String from,@QueryParam("to") String to,@QueryParam("cursor") String cursor,
            @QueryParam("limit") @DefaultValue("20") String limit){
        return caller.require(Permission.CONFIGURE).chain(context->audit.search(context,new AuditRepository.Filter(
                choice(action,AuditEvent.Action.class,"action"),choice(type,AuditEvent.ResourceType.class,"resourceType"),
                resource==null?null:HttpInputs.uuid(resource,"resourceId"),instant(from,"from"),instant(to,"to"),decode(cursor)),
                HttpInputs.integer(limit,"limit")).map(page->new Page(page.items().stream().map(View::of).toList(),encode(page.next()))));
    }
    private static <E extends Enum<E>> E choice(String value,Class<E> type,String field){
        if(value==null)return null;
        try{return Enum.valueOf(type,value);}catch(IllegalArgumentException e){throw UseCaseFailure.invalid(field,"Unknown filter value.");}
    }
    private static Instant instant(String value,String field){
        if(value==null)return null;
        try{if(!value.endsWith("Z"))throw new IllegalArgumentException();return Instant.parse(value);}
        catch(Exception failure){throw UseCaseFailure.invalid(field,"Use a UTC ISO-8601 instant.");}
    }
    private static String encode(AuditRepository.Cursor cursor){
        if(cursor==null)return null;
        return Base64.getUrlEncoder().withoutPadding().encodeToString((cursor.at()+"|"+cursor.id()).getBytes(StandardCharsets.US_ASCII));
    }
    private static AuditRepository.Cursor decode(String cursor){
        if(cursor==null)return null;
        try{
            if(cursor.length()>160)throw new IllegalArgumentException();
            String[] parts=new String(Base64.getUrlDecoder().decode(cursor),StandardCharsets.US_ASCII).split("\\|",-1);
            if(parts.length!=2)throw new IllegalArgumentException();
            UUID id=UUID.fromString(parts[1]);if(!id.toString().equals(parts[1]))throw new IllegalArgumentException();
            return new AuditRepository.Cursor(Instant.parse(parts[0]),id);
        }catch(Exception failure){throw UseCaseFailure.invalid("cursor","Invalid audit cursor.");}
    }
}
