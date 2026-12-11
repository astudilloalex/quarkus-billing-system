package com.astudillo.billing.location.adapter.persistence;

import io.quarkus.hibernate.reactive.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;

@ApplicationScoped
public class EmissionPointRows implements PanacheRepositoryBase<EmissionPointEntity, UUID> {}
