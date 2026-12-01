package com.astudillo.billing.issuer.application;

import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.shared.domain.RecordStatus;
import io.smallrye.mutiny.Uni;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

public interface IssuerRepository {
    Uni<Issuer> insert(Issuer issuer);
    Uni<Optional<Issuer>> findIssuer(UUID tenantId, UUID issuerId);
    Uni<List<Issuer>> list(UUID tenantId, RecordStatus status, UUID after, int limit);
    Uni<Optional<Issuer>> update(UUID tenantId, UUID issuerId, UnaryOperator<Issuer> change);
}
