package com.astudillo.billing.debitnote.application;

import com.astudillo.billing.fiscal.application.*;
import com.astudillo.billing.fiscal.domain.*;
import com.astudillo.billing.issuance.application.IssuanceValidation;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.location.domain.EmissionSite;
import com.astudillo.billing.shared.domain.DocumentType;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.*;
import static com.astudillo.billing.fiscal.application.FiscalFields.values;
import static com.astudillo.billing.fiscal.application.FiscalValidation.validated;

@ApplicationScoped
public class DebitNoteValidation implements IssuanceValidation {
    private final SalesValidation sales;
    private final ModifiedInvoiceValidation references;
    public DebitNoteValidation(SalesValidation sales,ModifiedInvoiceValidation references){this.sales=sales;this.references=references;}

    @Override public Uni<Map<String,Object>> validate(IssuanceCommand command,EmissionSite site){
        if(command.documentType()!=DocumentType.DEBIT_NOTE)throw new IllegalArgumentException("A debit note command is required.");
        var input=new FiscalFields(command.businessData()).only("buyer","modifiedDocument","reasons","taxes","additionalFields");
        var reasons=new ArrayList<Map<String,Object>>();var amounts=new ArrayList<BigDecimal>();
        for(var item:input.objects("reasons",1,1000)){
            item.only("description","amount");
            var description=item.text("description",300);var amount=item.money("amount");
            if(amount.signum()==0)throw item.invalid("amount","A positive charge is required.");
            reasons.add(values("description",description,"amount",amount));amounts.add(amount);
        }
        return references.reference(input.object("modifiedDocument"),command.issueDate())
                .chain(reference->sales.party(input.object("buyer"),DocumentType.DEBIT_NOTE,FiscalIdentification.Party.BUYER,command.issueDate())
                        .chain(buyer->sales.taxes(input,"taxes",reference.issueDate()).map(taxes->{
                            var totals=validated(()->ExactAmounts.debit(amounts,taxes));
                            SalesValidation.totalWidths(totals.reasonTotal(),BigDecimal.ZERO,totals.debitTotal(),totals.taxes());
                            return values("buyer",buyer.snapshot(),"modifiedDocument",reference.snapshot(),"reasons",List.copyOf(reasons),
                                    "subtotal",totals.reasonTotal(),"taxTotals",SalesValidation.taxSnapshots(totals.taxes()),
                                    "total",totals.debitTotal(),"additionalFields",SalesValidation.additional(input,SalesValidation.contacts(buyer,true)));
                        })));
    }
}
