package com.astudillo.billing.numbering.application;

import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.numbering.domain.FiscalSeries;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;

@ApplicationScoped
public class SequenceService {
    public record Allocation(FiscalSeries series,int number) {}
    private final LocationRepository locations;
    private final SequenceRepository counters;
    public SequenceService(LocationRepository locations,SequenceRepository counters) {this.locations=locations;this.counters=counters;}

    public Uni<Integer> read(CallerContext caller,UUID point,DocumentType type,SriEnvironment environment) {
        requireAdmin(caller);
        return series(caller.tenantId(),null,point,type,environment,false).chain(counters::read);
    }

    public Uni<Integer> cutover(CallerContext caller,UUID point,DocumentType type,SriEnvironment environment,int lastUsed) {
        requireAdmin(caller);
        if(lastUsed<0 || lastUsed>FiscalSeries.MAX_SEQUENCE) throw UseCaseFailure.invalid("lastUsed","Must be between 0 and 999999999.");
        return series(caller.tenantId(),null,point,type,environment,false).chain(s -> counters.cutover(s,lastUsed));
    }

    /** Called by an issuance transaction; the caller must commit or roll back registration and reservation together. */
    public Uni<Allocation> allocate(UUID tenant,UUID expectedIssuer,UUID point,DocumentType type,SriEnvironment environment) {
        return series(tenant,expectedIssuer,point,type,environment,true).chain(s -> counters.allocate(s).map(n -> new Allocation(s,n)));
    }

    private Uni<FiscalSeries> series(UUID tenant,UUID expectedIssuer,UUID point,DocumentType type,SriEnvironment environment,boolean issuance) {
        return locations.resolvePoint(tenant,point).map(opt -> {
            var site=opt.orElseThrow(SequenceService::notFound);
            if(expectedIssuer!=null && !expectedIssuer.equals(site.issuer().id())) throw notFound();
            if(issuance && !site.eligible()) throw new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,"INACTIVE_LOCATION","The issuing location is inactive.");
            return FiscalSeries.from(site,type,environment);
        });
    }
    private static void requireAdmin(CallerContext c) {
        if(!c.permits(CallerContext.Permission.CONFIGURE)) throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","You do not have permission for this operation.");
    }
    private static UseCaseFailure notFound() {
        return new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found.");
    }
}
