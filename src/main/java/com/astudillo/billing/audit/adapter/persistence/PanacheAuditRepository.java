package com.astudillo.billing.audit.adapter.persistence;

import com.astudillo.billing.audit.application.AuditRepository;
import com.astudillo.billing.audit.domain.AuditEvent;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.*;

@ApplicationScoped
public class PanacheAuditRepository implements AuditRepository,PanacheRepositoryBase<AuditEventEntity,UUID>{
    @Override public Uni<Void> append(AuditEvent event){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required."));
            return persist(new AuditEventEntity(event)).replaceWithVoid();
        });
    }
    @Override public Uni<List<AuditEvent>> search(UUID tenant,Filter filter,int limit){
        var hql=new StringBuilder("from AuditFeedEntity where tenantId=:tenant");
        var params=new LinkedHashMap<String,Object>();params.put("tenant",tenant);
        add(hql,params,"action=:action","action",filter.action());
        add(hql,params,"resourceType=:type","type",filter.resourceType());
        add(hql,params,"resourceId=:resource","resource",filter.resourceId());
        add(hql,params,"occurredAt>=:fromTime","fromTime",filter.from());
        add(hql,params,"occurredAt<=:toTime","toTime",filter.to());
        if(filter.after()!=null){
            hql.append(" and (occurredAt<:at or (occurredAt=:at and id<:id))");
            params.put("at",filter.after().at());params.put("id",filter.after().id());
        }
        hql.append(" order by occurredAt desc,id desc");
        return Panache.withSession(()->Panache.getSession().chain(session->{
            var q=session.createQuery(hql.toString(),AuditFeedEntity.class).setMaxResults(limit);
            params.forEach(q::setParameter);
            return q.getResultList().map(rows->rows.stream().map(AuditFeedEntity::toDomain).toList());
        }));
    }
    private static void add(StringBuilder hql,Map<String,Object> params,String where,String name,Object value){
        if(value!=null){hql.append(" and ").append(where);params.put(name,value);}
    }
}
