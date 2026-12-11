package com.astudillo.billing.document.adapter.persistence;

import io.quarkus.hibernate.reactive.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;

@ApplicationScoped
public class DocumentCounterpartyRows implements PanacheRepositoryBase<DocumentCounterpartyEntity,UUID> {}
