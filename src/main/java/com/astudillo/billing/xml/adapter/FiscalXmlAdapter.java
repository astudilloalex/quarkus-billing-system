package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.application.FiscalXml;
import com.astudillo.billing.xml.application.FiscalXmlFailure;
import static com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.*;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.util.*;

@ApplicationScoped
public class FiscalXmlAdapter implements FiscalXml {
    private final LocalSchemaRegistry registry;
    private final FiscalXmlSerializer serializer;
    private final Instance<FiscalWireMapper> mappers;

    public FiscalXmlAdapter(Instance<FiscalWireMapper> mappers,
            @ConfigProperty(name="billing.sri.provider-ruc-required") boolean providerRequired,
            @ConfigProperty(name="billing.sri.provider-ruc") Optional<String> providerRuc) {
        this.registry=LocalSchemaRegistry.fromClasspath();
        this.serializer=new FiscalXmlSerializer(new ProviderRucPolicy(registry.providerFieldName(),providerRuc,providerRequired));
        this.mappers=mappers;
    }

    @Override public Uni<Prepared> prepare(FiscalDocument document) {
        return VertxContextSupport.executeBlocking(()-> {
            var identity=document.identity();
            DocumentType type=identity.series().documentType();
            SriXmlDefinition.select(type,identity.schemaVersion());
            var matching=mappers.stream().filter(mapper->mapper.type()==type).toList();
            if(matching.size()!=1)
                throw new FiscalXmlFailure(UNSUPPORTED_CONTRACT,"An implementation of the selected fiscal wire mapping is not available.");
            var bytes=serializer.serialize(document,matching.getFirst().map(document));
            return new Prepared(bytes,registry.validate(type,identity.schemaVersion(),bytes,Stage.UNSIGNED));
        });
    }

    @Override public Uni<Validation> validate(DocumentType type,String version,byte[] bytes,Stage stage) {
        byte[] copy=bytes==null?null:bytes.clone();
        return VertxContextSupport.executeBlocking(()->registry.validate(type,version,copy,stage));
    }
}
