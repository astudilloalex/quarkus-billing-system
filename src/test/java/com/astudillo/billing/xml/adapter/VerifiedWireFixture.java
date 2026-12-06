package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.xml.application.FiscalXml;
import java.util.Optional;

/** Independently exercise one typed mapper through the unchanged pinned schema. */
public final class VerifiedWireFixture {
    private VerifiedWireFixture(){}
    public static byte[] serialize(FiscalDocument document,FiscalWireMapper mapper){
        return serialize(document,mapper,Optional.empty());
    }
    public static byte[] serializeWithProvider(FiscalDocument document,FiscalWireMapper mapper,String provider){
        return serialize(document,mapper,Optional.of(provider));
    }
    private static byte[] serialize(FiscalDocument document,FiscalWireMapper mapper,Optional<String> provider){
        var registry=LocalSchemaRegistry.fromClasspath();
        var bytes=new FiscalXmlSerializer(new ProviderRucPolicy(registry.providerFieldName(),provider,provider.isPresent()))
                .serialize(document,mapper.map(document));
        var identity=document.identity();
        if(registry.validate(identity.series().documentType(),identity.schemaVersion(),bytes,FiscalXml.Stage.UNSIGNED)
                !=FiscalXml.Validation.FULL_SCHEMA)throw new AssertionError("Complete official schema validation required.");
        return bytes;
    }
}
