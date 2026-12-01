package com.astudillo.billing.artifact.application;

import com.astudillo.billing.artifact.domain.*;
import io.smallrye.mutiny.Uni;
import java.util.*;

public interface ArtifactRepository {
    /** Stored once, in the caller's transaction when present. Never modifies an existing artifact. */
    Uni<ArtifactMetadata> storeOnce(UUID tenant,UUID document,ArtifactKind kind,byte[] bytes);
    Uni<Optional<ArtifactMetadata>> metadata(UUID tenant,UUID document,ArtifactKind kind);
    Uni<List<ArtifactMetadata>> listMetadata(UUID tenant,UUID document);
    Uni<Optional<FiscalArtifact>> read(UUID tenant,UUID document,ArtifactKind kind);
}
