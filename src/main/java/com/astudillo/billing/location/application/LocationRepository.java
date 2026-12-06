package com.astudillo.billing.location.application;

import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.shared.domain.RecordStatus;
import io.smallrye.mutiny.Uni;
import java.util.*;
import java.util.function.UnaryOperator;

public interface LocationRepository {
    Uni<Establishment> insertEstablishment(Establishment establishment);
    Uni<Optional<Establishment>> findEstablishment(UUID tenant, UUID issuer, UUID id);
    Uni<List<Establishment>> listEstablishments(UUID tenant, UUID issuer, RecordStatus status, UUID after, int limit);
    Uni<Optional<Establishment>> updateEstablishment(UUID tenant, UUID issuer, UUID id, UnaryOperator<Establishment> change);
    Uni<EmissionPoint> insertPoint(EmissionPoint point);
    Uni<Optional<EmissionPoint>> findPoint(UUID tenant, UUID establishment, UUID id);
    Uni<List<EmissionPoint>> listPoints(UUID tenant, UUID establishment, RecordStatus status, UUID after, int limit);
    Uni<Optional<EmissionPoint>> updatePoint(UUID tenant, UUID establishment, UUID id, UnaryOperator<EmissionPoint> change);
    Uni<Optional<EmissionSite>> resolvePoint(UUID tenant, UUID point);
    /** Caller transaction: lock immutable ancestry in issuer/establishment/point order. */
    Uni<Optional<EmissionSite>> lockForIssuance(UUID tenant,UUID issuer,UUID point);
}
