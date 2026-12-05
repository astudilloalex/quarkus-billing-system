package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.application.*;
import io.smallrye.mutiny.Uni;
import java.util.Optional;

/**
 * Test-only port substitute to verify HTTP preview and mapper behavior while
 * the official fiscal ZIPs are unavailable. It NEVER asserts XSD validity
 * and cannot be used to validate a signed artifact.
 */
public final class UnvalidatedWireFixture implements FiscalXml {
    private final FiscalWireMapper mapper;
    public UnvalidatedWireFixture(FiscalWireMapper mapper){this.mapper=mapper;}

    public static byte[] serialize(FiscalDocument document,FiscalWireMapper mapper){
        return new FiscalXmlSerializer(new ProviderRucPolicy(Optional.empty(),Optional.empty(),false))
                .serialize(document,mapper.map(document));
    }
    public static byte[] serializeWithProvider(FiscalDocument document,FiscalWireMapper mapper,String providerTaxId){
        return new FiscalXmlSerializer(new ProviderRucPolicy(LocalSchemaRegistry.fromClasspath().providerFieldName(),
                Optional.of(providerTaxId),true)).serialize(document,mapper.map(document));
    }
    @Override public Uni<Prepared> prepare(FiscalDocument document){
        // Mock the preparation boundary, not an official schema. The
        // preview service only consumes the unsigned bytes in this test.
        return Uni.createFrom().item(new Prepared(serialize(document,mapper),Validation.DEFERRED_TO_SIGNATURE));
    }
    @Override public Uni<Validation> validate(DocumentType type,String version,byte[] bytes,Stage stage){
        return Uni.createFrom().failure(new FiscalXmlFailure(FiscalXmlFailure.Kind.CONTRACT_UNAVAILABLE,
                "The synthetic mapper fixture has no official fiscal schema."));
    }
}
