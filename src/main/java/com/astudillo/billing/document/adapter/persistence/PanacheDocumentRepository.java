package com.astudillo.billing.document.adapter.persistence;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.application.DocumentSearch;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.event.application.DocumentEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.util.*;

@ApplicationScoped
public class PanacheDocumentRepository implements PanacheRepositoryBase<DocumentEntity,UUID>,DocumentRepository {
    private final TransitionRows events;
    private final DocumentCounterpartyRows counterparties;
    private final ObjectMapper mapper;
    private final DocumentEventRepository publisher;
    public PanacheDocumentRepository(TransitionRows events,DocumentCounterpartyRows counterparties,ObjectMapper mapper,DocumentEventRepository publisher) {
        this.events=events;this.counterparties=counterparties;this.mapper=mapper;this.publisher=publisher;
    }

    @Override
    public Uni<FiscalDocument> insert(FiscalDocument d,String actor,String source) {
        if(d.state()!=DocumentState.QUEUED || d.version()!=0)
            return Uni.createFrom().failure(new IllegalArgumentException("Only newly accepted documents may be inserted."));
        var transition=DocumentTransition.accepted(d,actor,source);
        return Panache.withTransaction(() -> persistAndFlush(new DocumentEntity(d,mapper))
            .chain(() -> events.persistAndFlush(new TransitionEntity(transition,mapper)))
            .chain(()->indexCounterparties(d)).chain(()->publisher.append(d,transition)).replaceWith(d));
    }

    private Uni<Void> indexCounterparties(FiscalDocument document){
        Uni<Void> work=Uni.createFrom().voidItem();
        for(String number:DocumentParties.identifications(document)){
            work=work.chain(()->counterparties.persist(new DocumentCounterpartyEntity(document.identity().series().tenantId(),
                    document.identity().id(),number)).replaceWithVoid());
        }
        return work;
    }

    @Override public Uni<List<DocumentSummary>> search(UUID tenant,DocumentSearch filters,int fetchLimit){
        if(fetchLimit<1||fetchLimit>101)return Uni.createFrom().failure(new IllegalArgumentException("Invalid document query limit."));
        var hql=new StringBuilder("""
                select new com.astudillo.billing.document.adapter.persistence.DocumentSummaryRow(
                d.id,d.issuerId,d.establishmentId,d.emissionPointId,d.documentType,d.status,d.environment,d.issueDate,
                d.sequence,d.accessKey,d.acceptedAt,d.updatedAt,d.authorizationNumber,d.authorizationAt,d.authorizationOffsetSeconds)
                from DocumentEntity d where d.tenantId=:tenant
                """);
        var parameters=new LinkedHashMap<String,Object>();parameters.put("tenant",tenant);
        addFilter(hql,parameters,"d.issuerId = :issuer","issuer",filters.issuerId());
        addFilter(hql,parameters,"d.establishmentId = :establishment","establishment",filters.establishmentId());
        addFilter(hql,parameters,"d.emissionPointId = :point","point",filters.emissionPointId());
        addFilter(hql,parameters,"d.documentType = :type","type",filters.documentType());
        addFilter(hql,parameters,"d.status = :status","status",filters.status());
        addFilter(hql,parameters,"d.accessKey = :key","key",filters.accessKey());
        addFilter(hql,parameters,"d.issueDate >= :issuedFrom","issuedFrom",filters.issuedFrom());
        addFilter(hql,parameters,"d.issueDate <= :issuedTo","issuedTo",filters.issuedTo());
        addFilter(hql,parameters,"exists (select p.id from DocumentCounterpartyEntity p where p.tenantId=d.tenantId and p.documentId=d.id and p.identificationNumber=:party)",
                "party",filters.counterpartyIdentification());
        if(filters.after()!=null){
            hql.append(" and (d.acceptedAt < :afterTime or (d.acceptedAt = :afterTime and d.id < :afterId))");
            parameters.put("afterTime",filters.after().createdAt());parameters.put("afterId",filters.after().id());
        }
        hql.append(" order by d.acceptedAt desc,d.id desc");
        return Panache.withSession(()->Panache.getSession().chain(session->{
            var query=session.createQuery(hql.toString(),DocumentSummaryRow.class).setMaxResults(fetchLimit);
            parameters.forEach(query::setParameter);
            return query.getResultList().map(rows->rows.stream().map(DocumentSummaryRow::toDomain).toList());
        }));
    }

    private static void addFilter(StringBuilder hql,Map<String,Object> parameters,String predicate,String name,Object value){
        if(value!=null){hql.append(" and ").append(predicate);parameters.put(name,value);}
    }

    @Override
    public Uni<Optional<FiscalDocument>> findDocument(UUID tenant,UUID id) {
        return Panache.withSession(() -> find("tenantId = ?1 and id = ?2",tenant,id).firstResult()
            .map(e -> Optional.ofNullable(e).map(row -> row.toDomain(mapper))));
    }

    @Override
    public Uni<Optional<FiscalDocument>> lockDocument(UUID tenant,UUID id) {
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for document lock."));
            return find("tenantId = ?1 and id = ?2",tenant,id).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult()
                    .map(e->Optional.ofNullable(e).map(row->row.toDomain(mapper)));
        });
    }

    @Override public Uni<Optional<FiscalDocument>> lockDocumentInStates(UUID tenant,UUID id,Set<DocumentState> states) {
        if(states.isEmpty())return Uni.createFrom().item(Optional.empty());
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for document lock."));
            return find("tenantId = ?1 and id = ?2 and status in ?3",tenant,id,states)
                    .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult()
                    .map(e->Optional.ofNullable(e).map(row->row.toDomain(mapper)));
        });
    }

    @Override
    public Uni<TransitionResult> transition(UUID tenant,UUID id,long expectedVersion,DocumentState expectedState,TransitionCommand command) {
        return Panache.withTransaction(() -> find("tenantId = ?1 and id = ?2",tenant,id)
            .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult().chain(row -> {
                if(row==null) return Uni.createFrom().item(new TransitionResult(Outcome.NOT_FOUND,null));
                var before=row.toDomain(mapper);
                var decision=DocumentLifecycle.evaluate(before,command);
                if(decision.kind()==DocumentLifecycle.DecisionKind.NO_OP)
                    return Uni.createFrom().item(new TransitionResult(Outcome.NO_OP,before));
                if(before.version()!=expectedVersion || before.state()!=expectedState)
                    return Uni.createFrom().item(new TransitionResult(Outcome.STALE,before));
                if(decision.kind()==DocumentLifecycle.DecisionKind.INVALID)
                    return Uni.createFrom().item(new TransitionResult(Outcome.INVALID,before));
                var updated=decision.document();
                row.apply(updated,mapper);
                var transition=DocumentTransition.changed(before,updated,command);
                return events.persistAndFlush(new TransitionEntity(transition,mapper))
                    .chain(()->publisher.append(updated,transition)).replaceWith(new TransitionResult(Outcome.APPLIED,updated));
            }));
    }

    @Override
    public Uni<List<DocumentTransition>> history(UUID tenant,UUID id) {
        return Panache.withSession(() -> events.find("tenantId = ?1 and documentId = ?2 order by version",tenant,id)
            .list().map(rows -> rows.stream().map(row -> row.toDomain(mapper)).toList()));
    }
}
