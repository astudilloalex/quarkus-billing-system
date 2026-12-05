package com.astudillo.billing.issuance.adapter.preparation;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.issuance.application.IssuancePreparation;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.ReviewReason;
import com.astudillo.billing.signature.application.*;
import com.astudillo.billing.xml.application.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;

/** The production preparation bridge; it does not bypass either official adapter. */
@ApplicationScoped
public class XmlSigningPreparation implements IssuancePreparation {
    private final FiscalXml xml;
    private final FiscalSigner signer;

    public XmlSigningPreparation(FiscalXml xml,FiscalSigner signer){this.xml=xml;this.signer=signer;}

    @Override public Uni<byte[]> unsigned(FiscalDocument document){
        return xml.prepare(document).map(FiscalXml.Prepared::bytes)
                .onFailure(FiscalXmlFailure.class).transform(XmlSigningPreparation::xmlFailure);
    }

    @Override public Uni<byte[]> sign(FiscalDocument document,UUID certificateVersion,byte[] unsigned){
        var identity=document.identity();var series=identity.series();
        // Revalidate even if a previous process committed the unsigned bytes.
        // If the pinned schema requires a signature, only its unsigned-stage
        // exception is permitted; the signed result must pass the full schema.
        return xml.validate(series.documentType(),identity.schemaVersion(),unsigned,FiscalXml.Stage.UNSIGNED)
                .chain(()->signer.sign(series.tenantId(),series.issuerId(),certificateVersion,unsigned))
                .map(FiscalSigner.Signed::bytes)
                .onFailure(FiscalXmlFailure.class).transform(XmlSigningPreparation::xmlFailure)
                .onFailure(SigningFailure.class).transform(XmlSigningPreparation::signingFailure);
    }

    @Override public Uni<Void> validateSigned(FiscalDocument document,byte[] signed){
        var identity=document.identity();
        return xml.validate(identity.series().documentType(),identity.schemaVersion(),signed,FiscalXml.Stage.SIGNED)
                .invoke(result->{
                    if(result!=FiscalXml.Validation.FULL_SCHEMA)throw new Failure(ReviewReason.PREPARATION_UNAVAILABLE);
                }).replaceWithVoid().onFailure(FiscalXmlFailure.class).transform(XmlSigningPreparation::xmlFailure);
    }

    private static Failure xmlFailure(Throwable failure){
        var reason=switch(((FiscalXmlFailure)failure).kind()){
            case INVALID_XML, INVALID_WIRE_DATA -> ReviewReason.INVALID_XML;
            case CONTRACT_UNAVAILABLE, UNSUPPORTED_CONTRACT -> ReviewReason.PREPARATION_UNAVAILABLE;
            case PROVIDER_CONFIGURATION -> ReviewReason.LOCAL_PREPARATION_FAILED;
        };
        return new Failure(reason);
    }

    private static Failure signingFailure(Throwable failure){
        var reason=switch(((SigningFailure)failure).kind()){
            case INVALID_XML -> ReviewReason.INVALID_XML;
            case CREDENTIAL_UNAVAILABLE -> ReviewReason.SIGNER_UNAVAILABLE;
            case SIGNING_ERROR -> ReviewReason.LOCAL_PREPARATION_FAILED;
        };
        return new Failure(reason);
    }
}
