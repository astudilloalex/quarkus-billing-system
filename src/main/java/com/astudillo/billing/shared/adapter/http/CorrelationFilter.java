package com.astudillo.billing.shared.adapter.http;

import com.astudillo.billing.shared.adapter.observability.CorrelationContext;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.*;
import jakarta.ws.rs.ext.Provider;
import java.util.UUID;

@Provider
@Priority(Priorities.AUTHENTICATION-1)
public class CorrelationFilter implements ContainerRequestFilter,ContainerResponseFilter {
    @Override public void filter(ContainerRequestContext request){
        String header=request.getHeaderString(CorrelationContext.HEADER);UUID id=null;
        if(header!=null&&header.length()==36){
            try{UUID parsed=UUID.fromString(header);if(parsed.toString().equalsIgnoreCase(header))id=parsed;}
            catch(IllegalArgumentException ignored){ /* Never log a supplied value. */ }
        }
        if(id==null)id=UUID.randomUUID();
        request.setProperty(CorrelationContext.HEADER,id);
        CorrelationContext.assign(id);
    }
    @Override public void filter(ContainerRequestContext request,ContainerResponseContext response){
        Object id=request.getProperty(CorrelationContext.HEADER);
        if(id instanceof UUID uuid)response.getHeaders().putSingle(CorrelationContext.HEADER,uuid.toString());
    }
}
