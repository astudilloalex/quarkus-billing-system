package com.astudillo.billing.issuance.application;

import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.location.domain.EmissionSite;
import io.smallrye.mutiny.Uni;
import java.util.Map;

/** Type-specific fiscal validation returns the immutable accepted data, including computed amounts. */
@FunctionalInterface
public interface IssuanceValidation {
    Uni<Map<String,Object>> validate(IssuanceCommand command,EmissionSite site);
}
