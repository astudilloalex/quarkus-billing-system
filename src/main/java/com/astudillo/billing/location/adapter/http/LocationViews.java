package com.astudillo.billing.location.adapter.http;

import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.shared.domain.RecordStatus;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public final class LocationViews {
    private LocationViews() {}

    public record EstablishmentView(UUID id, UUID issuerId, String code, String address, RecordStatus status,
                                    Instant createdAt, Instant updatedAt) {
        public static EstablishmentView from(Establishment e) {
            return new EstablishmentView(e.id(), e.issuerId(), e.code(), e.address(), e.status(), e.createdAt(), e.updatedAt());
        }
    }
    public record PointView(UUID id, UUID establishmentId, String code, @Schema(nullable = true) String description,
                              RecordStatus status, Instant createdAt, Instant updatedAt) {
        public static PointView from(EmissionPoint p) {
            return new PointView(p.id(), p.establishmentId(), p.code(), p.description(), p.status(), p.createdAt(), p.updatedAt());
        }
    }
}
