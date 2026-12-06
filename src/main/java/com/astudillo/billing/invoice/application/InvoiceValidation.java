package com.astudillo.billing.invoice.application;

import com.astudillo.billing.fiscal.application.*;
import com.astudillo.billing.fiscal.domain.*;
import com.astudillo.billing.issuance.application.IssuanceValidation;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.location.domain.EmissionSite;
import com.astudillo.billing.shared.domain.DocumentType;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Map;
import static com.astudillo.billing.fiscal.application.FiscalFields.values;
import static com.astudillo.billing.fiscal.application.FiscalValidation.validated;

@ApplicationScoped
public class InvoiceValidation implements IssuanceValidation {
    private final SalesValidation sales;
    public InvoiceValidation(SalesValidation sales){this.sales=sales;}

    @Override public Uni<Map<String,Object>> validate(IssuanceCommand command,EmissionSite site){
        if(command.documentType()!=DocumentType.INVOICE)throw new IllegalArgumentException("An invoice command is required.");
        var input=new FiscalFields(command.businessData()).only("buyer","lines","payments","dispatchGuideNumber","additionalFields");
        var date=command.issueDate();
        String dispatch=input.optionalCode("dispatchGuideNumber","[0-9]{3}-[0-9]{3}-[0-9]{9}",17);
        return sales.party(input.object("buyer"),DocumentType.INVOICE,FiscalIdentification.Party.BUYER,date)
                .chain(buyer->sales.lines(input,date).chain(lines->sales.payments(input,date).map(payments->{
                    var totals=validated(()->ExactAmounts.invoice(lines.stream().map(SalesValidation.SaleLine::amounts).toList()));
                    validated(()->{ExactAmounts.requirePaymentsMatch(totals.totalPayable(),payments.stream().map(SalesValidation.Payment::amount).toList());
                        FiscalIdentification.validateFinalConsumerTotal(buyer.identification(),totals.totalPayable(),"buyer");return Boolean.TRUE;});
                    SalesValidation.totalWidths(totals.subtotal(),totals.totalDiscount(),totals.totalPayable(),totals.taxes());
                    return values("buyer",buyer.snapshot(),"lines",SalesValidation.lineSnapshots(lines,totals.lines()),
                            "payments",payments.stream().map(SalesValidation.Payment::snapshot).toList(),
                            "dispatchGuideNumber",dispatch,"additionalFields",SalesValidation.additional(input,SalesValidation.contacts(buyer,false)),
                            "subtotal",totals.subtotal(),"totalDiscount",totals.totalDiscount(),"taxTotals",SalesValidation.taxSnapshots(totals.taxes()),
                            "total",totals.totalPayable());
                })));
    }
}
