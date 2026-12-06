package com.astudillo.billing.purchasesettlement.application;

import com.astudillo.billing.fiscal.application.*;
import com.astudillo.billing.fiscal.domain.*;
import com.astudillo.billing.issuance.application.IssuanceValidation;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.location.domain.EmissionSite;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.DocumentType;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Map;
import static com.astudillo.billing.fiscal.application.FiscalFields.values;
import static com.astudillo.billing.fiscal.application.FiscalValidation.validated;

/** Identified domestic/foreign supplier and ordinary VAT-only purchase profile.
 * The selected guide marks payment terms required; reimbursement and fiscal
 * machine profiles are intentionally not inferred from an invoice. */
@ApplicationScoped
public class PurchaseSettlementValidation implements IssuanceValidation {
    private final SalesValidation sales;
    public PurchaseSettlementValidation(SalesValidation sales){this.sales=sales;}
    @Override public Uni<Map<String,Object>> validate(IssuanceCommand command,EmissionSite site){
        if(command.documentType()!=DocumentType.PURCHASE_SETTLEMENT)throw new IllegalArgumentException("A purchase settlement command is required.");
        var input=new FiscalFields(command.businessData()).only("supplier","lines","payments","additionalFields");
        var date=command.issueDate();
        return sales.party(input.object("supplier"),DocumentType.PURCHASE_SETTLEMENT,FiscalIdentification.Party.SUPPLIER,date)
                .chain(supplier->sales.lines(input,date).chain(lines->sales.payments(input,date).map(payments->{
                    for(int i=0;i<payments.size();i++)if(payments.get(i).term()==null)
                        throw UseCaseFailure.invalid("payments["+i+"].term","Purchase settlement payments require an explicit term and time unit.");
                    var totals=validated(()->ExactAmounts.invoice(lines.stream().map(SalesValidation.SaleLine::amounts).toList()));
                    validated(()->{
                        ExactAmounts.requirePaymentsMatch(totals.totalPayable(),payments.stream().map(SalesValidation.Payment::amount).toList());
                        return Boolean.TRUE;
                    });
                    SalesValidation.totalWidths(totals.subtotal(),totals.totalDiscount(),totals.totalPayable(),totals.taxes());
                    return values("supplier",supplier.snapshot(),"lines",SalesValidation.lineSnapshots(lines,totals.lines()),
                            "payments",payments.stream().map(SalesValidation.Payment::snapshot).toList(),
                            "additionalFields",SalesValidation.additional(input,SalesValidation.contacts(supplier,false)),
                            "subtotal",totals.subtotal(),"totalDiscount",totals.totalDiscount(),"taxTotals",SalesValidation.taxSnapshots(totals.taxes()),
                            "total",totals.totalPayable());
                })));
    }
}
