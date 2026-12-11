package com.astudillo.billing.issuance.adapter.persistence;

import io.quarkus.hibernate.reactive.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;

@ApplicationScoped
class IssuanceMetadataRows implements PanacheRepositoryBase<IssuanceMetadataEntity,UUID> {}
