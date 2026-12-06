package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.xml.application.FiscalXmlFailure;
import com.astudillo.billing.xml.adapter.FiscalWireMapper.AdditionalField;
import static com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.*;
import java.util.*;

/**
 * The field name is sourced from the verified technical contract, not a
 * client request or the legacy adapter's spelling. The configured tax ID
 * is authoritative; a client cannot override it.
 */
final class ProviderRucPolicy {
    // Alias used by the pinned upstream implementation. Never emit it merely
    // because upstream used it: the verified Annex 26 field is authoritative.
    private final Optional<String> verifiedName;
    private final Optional<String> configuredRuc;
    private final boolean required;

    ProviderRucPolicy(Optional<String> verifiedName,Optional<String> configuredRuc,boolean required) {
        this.verifiedName=verifiedName.filter(name->!name.isBlank());
        this.configuredRuc=configuredRuc.filter(value->!value.isBlank());
        this.required=required;
    }

    List<AdditionalField> fields(List<AdditionalField> submitted) {
        boolean suppliedReserved=submitted.stream().anyMatch(field-> isReserved(field.name()));
        if(verifiedName.isEmpty() && (required || configuredRuc.isPresent() || suppliedReserved))
            throw new FiscalXmlFailure(CONTRACT_UNAVAILABLE,"The official provider additional-field spelling has not been verified.");
        if(required && configuredRuc.isEmpty())
            throw new FiscalXmlFailure(PROVIDER_CONFIGURATION,"A provider tax ID must be configured for third-party billing.");
        if(configuredRuc.isPresent() && !configuredRuc.get().matches("[0-9]{13}"))
            throw new FiscalXmlFailure(PROVIDER_CONFIGURATION,"The configured provider tax ID must contain 13 ASCII digits.");

        var result=new ArrayList<AdditionalField>();
        for(var field:submitted) {
            if(isReserved(field.name())) {
                if(configuredRuc.isEmpty() || !configuredRuc.get().equals(field.value()))
                    throw new FiscalXmlFailure(INVALID_WIRE_DATA,"A client-supplied provider field conflicts with the trusted configuration.");
            } else result.add(field);
        }
        configuredRuc.ifPresent(ruc->result.add(new AdditionalField(verifiedName.orElseThrow(),ruc)));
        return List.copyOf(result);
    }

    private boolean isReserved(String name) {
        if(name==null)return false;
        String normalized=name.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
        return Set.of("rucproveedor","rucproveedorsistema","rucproveedordelsistema").contains(normalized)
                || verifiedName.filter(name::equals).isPresent();
    }
}
