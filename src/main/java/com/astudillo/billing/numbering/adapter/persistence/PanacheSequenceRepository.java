package com.astudillo.billing.numbering.adapter.persistence;

import com.astudillo.billing.numbering.application.SequenceRepository;
import com.astudillo.billing.numbering.domain.FiscalSeries;
import com.astudillo.billing.shared.application.UseCaseFailure;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.hibernate.reactive.mutiny.Mutiny;
import java.util.UUID;

@ApplicationScoped
public class PanacheSequenceRepository implements PanacheRepositoryBase<SequenceEntity,UUID>,SequenceRepository {
    // Both the logical and the physical unique indexes must arbitrate the
    // first insert. Targeting only the physical constraint with DO UPDATE
    // can raise a concurrent unique violation from the other index.
    private static final String RESERVE="""
            WITH reservation AS (
                INSERT INTO billing.fiscal_sequences
                    (id,tenant_id,issuer_id,establishment_id,emission_point_id,issuer_tax_id,establishment_code,emission_point_code,document_type,environment,last_used)
                VALUES (:id,:tenant,:issuer,:establishment,:point,:taxId,:estCode,:pointCode,:type,:environment,:initial)
                ON CONFLICT DO NOTHING
                RETURNING last_used
            ) SELECT last_used FROM reservation
            """;
    private static final String UPDATE="""
            WITH advanced AS (
                UPDATE billing.fiscal_sequences
                SET last_used = %s
                WHERE tenant_id=:tenant AND issuer_id=:issuer AND establishment_id=:establishment AND emission_point_id=:point
                    AND issuer_tax_id=:taxId AND establishment_code=:estCode AND emission_point_code=:pointCode
                    AND document_type=:type AND environment=:environment AND %s
                RETURNING last_used
            ) SELECT last_used FROM advanced
            """;
    private static final String ALLOCATE=UPDATE.formatted("last_used + :initial","last_used < 999999999");
    private static final String CUTOVER=UPDATE.formatted(":initial","last_used <= :initial");

    @Override
    public Uni<Integer> allocate(FiscalSeries s) {
        return Panache.getSession().chain(session -> {
            if(session.currentTransaction()==null) return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for fiscal allocation."));
            return mutate(session,ALLOCATE,s,1)
                .chain(value -> value!=null?Uni.createFrom().item(value):readExisting(session,s).chain(previous ->
                    Uni.createFrom().failure(previous==null?unavailable():conflict("SEQUENCE_EXHAUSTED","The fiscal series is exhausted."))));
        });
    }

    @Override
    public Uni<Integer> cutover(FiscalSeries s,int lastUsed) {
        return Panache.withTransaction(() -> Panache.getSession().chain(session ->
            mutate(session,CUTOVER,s,lastUsed).chain(value -> value!=null?Uni.createFrom().item(value):readExisting(session,s).chain(previous ->
                Uni.createFrom().failure(previous==null?unavailable():conflict("SEQUENCE_DECREASE","A committed fiscal sequence cannot be decreased."))))));
    }

    @Override
    public Uni<Integer> read(FiscalSeries s) {
        return Panache.withSession(() -> Panache.getSession().chain(session -> readExisting(session,s)).map(n -> n==null?0:n));
    }

    private static Uni<Integer> mutate(Mutiny.Session session,String update,FiscalSeries s,int initial) {
        // In READ COMMITTED, a conflicting insert waits for the other
        // transaction's decision. The following *separate statement* sees
        // the committed row, even if it was invisible to the insert's
        // snapshot. UPDATE then atomically locks and advances only the
        // exact owning series; another tenant's physical conflict never
        // exposes or modifies that tenant's number.
        return session.createNativeQuery(RESERVE,Integer.class)
            .setParameter("id",UUID.randomUUID()).setParameter("tenant",s.tenantId()).setParameter("issuer",s.issuerId())
            .setParameter("establishment",s.establishmentId()).setParameter("point",s.emissionPointId())
            .setParameter("taxId",s.issuerTaxId()).setParameter("estCode",s.establishmentCode()).setParameter("pointCode",s.emissionPointCode())
            .setParameter("type",s.documentType().name()).setParameter("environment",s.environment().name()).setParameter("initial",initial)
            .getSingleResultOrNull().chain(reserved->{
                if(reserved!=null)return Uni.createFrom().item(reserved);
                return session.createNativeQuery(update,Integer.class).setParameter("tenant",s.tenantId()).setParameter("issuer",s.issuerId())
                    .setParameter("establishment",s.establishmentId()).setParameter("point",s.emissionPointId())
                    .setParameter("taxId",s.issuerTaxId()).setParameter("estCode",s.establishmentCode()).setParameter("pointCode",s.emissionPointCode())
                    .setParameter("type",s.documentType().name()).setParameter("environment",s.environment().name()).setParameter("initial",initial)
                    .getSingleResultOrNull();
            });
    }

    private static Uni<Integer> readExisting(Mutiny.Session session,FiscalSeries s) {
        return session.createQuery("""
                select s.lastUsed from SequenceEntity s where s.tenantId=:tenant and s.issuerId=:issuer and s.establishmentId=:establishment
                and s.emissionPointId=:point and s.documentType=:type and s.environment=:environment
                and s.issuerTaxId=:taxId and s.establishmentCode=:estCode and s.emissionPointCode=:pointCode
                """,Integer.class).setParameter("tenant",s.tenantId()).setParameter("issuer",s.issuerId())
            .setParameter("establishment",s.establishmentId()).setParameter("point",s.emissionPointId())
            .setParameter("type",s.documentType()).setParameter("environment",s.environment())
            .setParameter("taxId",s.issuerTaxId()).setParameter("estCode",s.establishmentCode()).setParameter("pointCode",s.emissionPointCode())
            .getSingleResultOrNull();
    }

    private static UseCaseFailure unavailable() { return conflict("SERIES_UNAVAILABLE","The fiscal series is unavailable."); }
    private static UseCaseFailure conflict(String code,String detail) { return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,code,detail); }
}
