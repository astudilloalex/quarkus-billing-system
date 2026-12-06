package com.astudillo.billing.creditnote.application;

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
public class CreditNoteValidation implements IssuanceValidation {
    private final SalesValidation sales;
    private final ModifiedInvoiceValidation references;
    public CreditNoteValidation(SalesValidation sales,ModifiedInvoiceValidation references){this.sales=sales;this.references=references;}

    @Override public Uni<Map<String,Object>> validate(IssuanceCommand command,EmissionSite site){
        if(command.documentType()!=DocumentType.CREDIT_NOTE)throw new IllegalArgumentException("A credit note command is required.");
        var input=new FiscalFields(command.businessData()).only("buyer","modifiedDocument","reason","lines","additionalFields");
        String reason=input.text("reason",300);
        return references.reference(input.object("modifiedDocument"),command.issueDate())
                .chain(reference->sales.party(input.object("buyer"),DocumentType.CREDIT_NOTE,FiscalIdentification.Party.BUYER,command.issueDate())
                        // VAT follows the source invoice's issue date, not today's rate.
                        .chain(buyer->sales.lines(input,reference.issueDate()).map(lines->{
                            var totals=validated(()->ExactAmounts.credit(lines.stream().map(SalesValidation.SaleLine::amounts).toList()));
                            if(totals.creditAdjustment().signum()==0)throw input.invalid("lines","A positive credit adjustment is required.");
                            SalesValidation.totalWidths(totals.subtotal(),totals.totalDiscount(),totals.creditAdjustment(),totals.taxes());
                            return values("buyer",buyer.snapshot(),"modifiedDocument",reference.snapshot(),"reason",reason,
                                    "lines",SalesValidation.lineSnapshots(lines,totals.lines()),"subtotal",totals.subtotal(),
                                    "totalDiscount",totals.totalDiscount(),"taxTotals",SalesValidation.taxSnapshots(totals.taxes()),
                                    "total",totals.creditAdjustment(),"additionalFields",SalesValidation.additional(input,SalesValidation.contacts(buyer,true)));
                        })));
    }
}
