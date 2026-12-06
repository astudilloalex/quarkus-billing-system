package com.astudillo.billing.location.application;

import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.application.CallerContext;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;

@ApplicationScoped
public class LocationService {
    private final LocationRepository repo;

    public LocationService(LocationRepository repo) { this.repo = repo; }

    public Uni<Establishment> createEstablishment(CallerContext caller, UUID issuer, String code, String address) {
        require(caller, Permission.CONFIGURE);
        var now = now();
        return validate(() -> repo.insertEstablishment(new Establishment(UUID.randomUUID(), caller.tenantId(),
            issuer, code, address, RecordStatus.ACTIVE, now, now)));
    }

    public Uni<EmissionPoint> createPoint(CallerContext caller, UUID establishment, String code, String description) {
        require(caller, Permission.CONFIGURE);
        var now = now();
        return validate(() -> repo.insertPoint(new EmissionPoint(UUID.randomUUID(), caller.tenantId(),
                establishment, code, description, RecordStatus.ACTIVE, now, now)));
    }

    public Uni<Establishment> getEstablishment(CallerContext caller, UUID issuer, UUID id) {
        require(caller, Permission.READ);
        return repo.findEstablishment(caller.tenantId(), issuer, id).map(item -> item.orElseThrow(LocationService::notFound));
    }

    public Uni<EmissionPoint> getPoint(CallerContext caller, UUID establishment, UUID id) {
        require(caller, Permission.READ);
        return repo.findPoint(caller.tenantId(), establishment, id).map(item -> item.orElseThrow(LocationService::notFound));
    }

    public Uni<KeysetPage<Establishment>> listEstablishments(CallerContext caller, UUID issuer, RecordStatus status, UUID after, int limit) {
        require(caller, Permission.READ); KeysetPage.validateLimit(limit);
        return repo.listEstablishments(caller.tenantId(), issuer, status, after, limit + 1)
                .map(rows -> KeysetPage.from(rows, limit, Establishment::id));
    }

    public Uni<KeysetPage<EmissionPoint>> listPoints(CallerContext caller, UUID establishment, RecordStatus status, UUID after, int limit) {
        require(caller, Permission.READ); KeysetPage.validateLimit(limit);
        return repo.listPoints(caller.tenantId(), establishment, status, after, limit + 1)
                .map(rows -> KeysetPage.from(rows, limit, EmissionPoint::id));
    }

    public Uni<Establishment> patchEstablishment(CallerContext caller, UUID issuer, UUID id,
                                                Change<String> address, Change<RecordStatus> status) {
        require(caller, Permission.CONFIGURE);
        return repo.updateEstablishment(caller.tenantId(), issuer, id, old -> validateValue(() ->
                new Establishment(old.id(), old.tenantId(), old.issuerId(), old.code(), address.orElse(old.address()),
                        status.orElse(old.status()), old.createdAt(), now())))
                .map(item -> item.orElseThrow(LocationService::notFound));
    }

    public Uni<EmissionPoint> patchPoint(CallerContext caller, UUID establishment, UUID id,
                                      Change<String> description, Change<RecordStatus> status) {
        require(caller, Permission.CONFIGURE);
        return repo.updatePoint(caller.tenantId(), establishment, id, old -> validateValue(() ->
                new EmissionPoint(old.id(), old.tenantId(), old.establishmentId(), old.code(),
                        description.orElse(old.description()), status.orElse(old.status()), old.createdAt(), now())))
                .map(item -> item.orElseThrow(LocationService::notFound));
    }

    public static UseCaseFailure notFound() {
        return new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND, "NOT_FOUND", "The resource was not found.");
    }

    public static void requireActive(RecordStatus status) {
        if (status != RecordStatus.ACTIVE) throw new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,
                "INACTIVE_PARENT", "An ancestor is inactive.");
    }

    private static <T> Uni<T> validate(Supplier<Uni<T>> operation) {
        try { return operation.get(); }
        catch (FieldViolation e) { return Uni.createFrom().failure(UseCaseFailure.invalid(e.field(), e.getMessage())); }
    }
    private static <T> T validateValue(Supplier<T> operation) {
        try { return operation.get(); }
        catch (FieldViolation e) { throw UseCaseFailure.invalid(e.field(), e.getMessage()); }
    }
    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
    private static void require(CallerContext caller, Permission permission) {
        if (!caller.permits(permission)) throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN, "FORBIDDEN",
                "You do not have permission for this operation.");
    }
}
