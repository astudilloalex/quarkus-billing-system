package com.astudillo.billing.document.adapter.persistence;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.util.*;

@ApplicationScoped
public class PanacheDocumentRepository implements PanacheRepositoryBase<DocumentEntity,UUID>,DocumentRepository {
    private final TransitionRows events;
    private final ObjectMapper mapper;
    public PanacheDocumentRepository(TransitionRows events,ObjectMapper mapper) {this.events=events;this.mapper=mapper;}

    @Override
    public Uni<FiscalDocument> insert(FiscalDocument d,String actor,String source) {
        if(d.state()!=DocumentState.QUEUED || d.version()!=0)
            return Uni.createFrom().failure(new IllegalArgumentException("Only newly accepted documents may be inserted."));
        return Panache.withTransaction(() -> persistAndFlush(new DocumentEntity(d,mapper))
            .chain(() -> events.persist(new TransitionEntity(DocumentTransition.accepted(d,actor,source),mapper))).replaceWith(d));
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
                return events.persist(new TransitionEntity(DocumentTransition.changed(before,updated,command),mapper))
                    .replaceWith(new TransitionResult(Outcome.APPLIED,updated));
            }));
    }

    @Override
    public Uni<List<DocumentTransition>> history(UUID tenant,UUID id) {
        return Panache.withSession(() -> events.find("tenantId = ?1 and documentId = ?2 order by version",tenant,id)
            .list().map(rows -> rows.stream().map(row -> row.toDomain(mapper)).toList()));
    }
}
