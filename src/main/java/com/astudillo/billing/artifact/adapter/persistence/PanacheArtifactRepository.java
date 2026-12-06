package com.astudillo.billing.artifact.adapter.persistence;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@ApplicationScoped
public class PanacheArtifactRepository implements ArtifactRepository,PanacheRepositoryBase<ArtifactEntity,UUID> {
    private static final String INSERT="""
        WITH inserted AS (
            INSERT INTO billing.fiscal_artifacts (id,tenant_id,document_id,kind,media_type,byte_length,sha256,content)
            SELECT :id,:tenant,:document,:kind,:media,:length,:digest,decode(:content,'hex')
            FROM billing.fiscal_documents WHERE tenant_id=:tenant AND id=:document
            ON CONFLICT ON CONSTRAINT uq_artifact_document_kind DO NOTHING
            RETURNING id
        ) SELECT id FROM inserted
        """;
    private static final String SCOPE="tenantId = ?1 and documentId = ?2";
    private static final String METADATA="""
        select new com.astudillo.billing.artifact.domain.ArtifactMetadata(
          a.id,a.tenantId,a.documentId,a.kind,a.mediaType,a.byteLength,a.sha256,a.createdAt)
        from ArtifactEntity a where a.tenantId=:tenant and a.documentId=:document
        """;

    @Override public Uni<ArtifactMetadata> storeOnce(UUID tenant,UUID document,ArtifactKind kind,byte[] bytes) {
        // Freeze input before any asynchronous work; the caller cannot mutate the stored payload.
        byte[] copy=Objects.requireNonNull(bytes).clone();
        Objects.requireNonNull(kind);
        String digest=sha256(copy);
        return Panache.withTransaction(() -> Panache.getSession().chain(session ->
            session.createNativeQuery(INSERT,UUID.class).setParameter("id",UUID.randomUUID())
                .setParameter("tenant",tenant).setParameter("document",document).setParameter("kind",kind.name())
                .setParameter("media",kind.mediaType()).setParameter("length",(long)copy.length)
                .setParameter("digest",digest).setParameter("content",HexFormat.of().formatHex(copy))
                .getSingleResultOrNull().chain(inserted -> find(SCOPE+" and kind = ?3",tenant,document,kind)
                    .firstResult().map(row -> {
                        if(row==null) throw new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND,"DOCUMENT_NOT_FOUND",
                            "The document does not exist in this tenant.");
                        if(!row.sha256.equals(digest) || !Arrays.equals(row.content,copy))
                            throw new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,"ARTIFACT_INTEGRITY_CONFLICT",
                                "An artifact of this kind already exists with different content.");
                        return row.metadata();
                    }))));
    }

    @Override public Uni<Optional<ArtifactMetadata>> metadata(UUID tenant,UUID document,ArtifactKind kind) {
        return Panache.withSession(() -> Panache.getSession().chain(session ->
            session.createQuery(METADATA+" and a.kind=:kind",ArtifactMetadata.class)
                .setParameter("tenant",tenant).setParameter("document",document).setParameter("kind",kind)
                .getSingleResultOrNull().map(Optional::ofNullable)));
    }

    @Override public Uni<List<ArtifactMetadata>> listMetadata(UUID tenant,UUID document) {
        return Panache.withSession(() -> Panache.getSession().chain(session ->
            session.createQuery(METADATA+" order by a.kind",ArtifactMetadata.class)
                .setParameter("tenant",tenant).setParameter("document",document).getResultList()));
    }

    @Override public Uni<Optional<FiscalArtifact>> read(UUID tenant,UUID document,ArtifactKind kind) {
        return Panache.withSession(() -> find(SCOPE+" and kind = ?3",tenant,document,kind).firstResult()
            .map(row -> Optional.ofNullable(row).map(a -> new FiscalArtifact(a.metadata(),a.content))));
    }

    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable",impossible); }
    }
}
