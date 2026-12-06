package com.astudillo.billing.invoice.application;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.fiscal.application.FiscalValidation;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.numbering.application.AccessKeyGenerator;
import com.astudillo.billing.numbering.domain.FiscalSeries;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.application.CallerContext;
import com.astudillo.billing.xml.application.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.util.UUID;

/** Read-only preview: no counter, certificate, document, artifact, job, signature or gateway dependency. */
@ApplicationScoped
public class InvoicePreviewService {
    public static final String NUMERIC_CODE="00000000";
    private final LocationRepository locations;
    private final InvoiceValidation validation;
    private final AccessKeyGenerator keys;
    private final FiscalXml xml;
    private final Clock clock;

    public InvoicePreviewService(LocationRepository locations,InvoiceValidation validation,AccessKeyGenerator keys,FiscalXml xml,Clock clock){
        this.locations=locations;this.validation=validation;this.keys=keys;this.xml=xml;this.clock=clock;
    }

    public Uni<byte[]> preview(CallerContext caller,IssuanceCommand command,String sequence){
        if(!caller.permits(CallerContext.Permission.COMMAND))return Uni.createFrom().failure(new UseCaseFailure(
                UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","The required operation is not permitted."));
        if(command.documentType()!=DocumentType.INVOICE||sequence==null||!sequence.matches("[0-9]{9}")||sequence.equals("000000000"))
            return Uni.createFrom().failure(UseCaseFailure.invalid("previewSequence","A positive nine-digit preview sequence is required."));
        return locations.resolvePoint(caller.tenantId(),command.emissionPointId()).chain(found->{
            var site=found.filter(item->item.issuer().id().equals(command.issuerId())).orElseThrow(()->new UseCaseFailure(
                    UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found."));
            if(!site.eligible())return Uni.createFrom().failure(new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,
                    "INACTIVE_LOCATION","The issuing hierarchy is inactive."));
            FiscalValidation.requireIssuerRuc(site.issuer().taxId());
            return validation.validate(command,site).chain(data->{
                var series=FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST);
                var generated=keys.generate(command.issueDate(),series,Integer.parseInt(sequence),NUMERIC_CODE);
                var identity=new DocumentIdentity(UUID.randomUUID(),series,command.issueDate(),sequence,generated.accessKey(),
                        NUMERIC_CODE,command.schemaVersion());
                var snapshot=new FiscalSnapshot(FiscalSnapshot.IssuerSnapshot.from(site),data);
                return xml.prepare(FiscalDocument.accepted(identity,snapshot,clock.instant())).map(FiscalXml.Prepared::bytes);
            });
        }).onFailure(FiscalXmlFailure.class).transform(failure->{
            var kind=((FiscalXmlFailure)failure).kind();
            if(kind==FiscalXmlFailure.Kind.INVALID_XML||kind==FiscalXmlFailure.Kind.INVALID_WIRE_DATA)
                return UseCaseFailure.invalid("body","The fiscal data does not satisfy the selected XML contract.");
            return new UseCaseFailure(UseCaseFailure.Kind.UNAVAILABLE,"FISCAL_CONTRACT_UNAVAILABLE",
                    "The fiscal XML contract or its required configuration is unavailable.");
        });
    }
}
