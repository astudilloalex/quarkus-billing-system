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
    private static final String INSERT="""
            WITH reservation AS (
                INSERT INTO billing.fiscal_sequences AS existing
                    (id,tenant_id,issuer_id,establishment_id,emission_point_id,issuer_tax_id,establishment_code,emission_point_code,document_type,environment,last_used)
                VALUES (:id,:tenant,:issuer,:establishment,:point,:taxId,:estCode,:pointCode,:type,:environment,:initial)
                ON CONFLICT ON CONSTRAINT uq_sequence_physical DO UPDATE SET last_used = %s
                    WHERE existing.tenant_id=EXCLUDED.tenant_id AND existing.issuer_id=EXCLUDED.issuer_id
                    AND existing.establishment_id=EXCLUDED.establishment_id AND existing.emission_point_id=EXCLUDED.emission_point_id
                    AND %s
                RETURNING last_used
            ) SELECT last_used FROM reservation
            """;
    private static final String ALLOCATE=INSERT.formatted("existing.last_used + 1","existing.last_used < 999999999");
    private static final String CUTOVER=INSERT.formatted("EXCLUDED.last_used","existing.last_used <= EXCLUDED.last_used");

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

    private static Uni<Integer> mutate(Mutiny.Session session,String sql,FiscalSeries s,int initial) {
        return session.createNativeQuery(sql,Integer.class)
            .setParameter("id",UUID.randomUUID()).setParameter("tenant",s.tenantId()).setParameter("issuer",s.issuerId())
            .setParameter("establishment",s.establishmentId()).setParameter("point",s.emissionPointId())
            .setParameter("taxId",s.issuerTaxId()).setParameter("estCode",s.establishmentCode()).setParameter("pointCode",s.emissionPointCode())
            .setParameter("type",s.documentType().name()).setParameter("environment",s.environment().name()).setParameter("initial",initial)
            .getSingleResultOrNull();
    }

    private static Uni<Integer> readExisting(Mutiny.Session session,FiscalSeries s) {
        return session.createQuery("""
                select s.lastUsed from SequenceEntity s where s.tenantId=:tenant and s.issuerId=:issuer and s.establishmentId=:establishment
                and s.emissionPointId=:point and s.documentType=:type and s.environment=:environment
                """,Integer.class).setParameter("tenant",s.tenantId()).setParameter("issuer",s.issuerId())
            .setParameter("establishment",s.establishmentId()).setParameter("point",s.emissionPointId())
            .setParameter("type",s.documentType()).setParameter("environment",s.environment()).getSingleResultOrNull();
    }

    private static UseCaseFailure unavailable() { return conflict("SERIES_UNAVAILABLE","The fiscal series is unavailable."); }
    private static UseCaseFailure conflict(String code,String detail) { return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,code,detail); }
}
