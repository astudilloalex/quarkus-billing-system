package com.astudillo.billing.fiscal.domain;

import com.astudillo.billing.fiscal.application.FiscalValidation;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.FieldViolation;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ExactAmountsTest {
    static BigDecimal d(String s){return new BigDecimal(s);}
    static ExactAmounts.TaxInput tax(String code,String rate,String base,String amount) {
        return new ExactAmounts.TaxInput(new ExactAmounts.Rate("2",code,d(rate),rate.equals("0")?"ZERO_RATE":"STANDARD"),d(rate),d(base),d(amount));
    }
    static ExactAmounts.Line line(String price,String code,String rate,String amount) {
        return new ExactAmounts.Line(d("1"),d(price),d("0.00"),List.of(tax(code,rate,price,amount)));
    }

    @Test
    void referenceDecimalAndGroupingVectors() {
        var decimals=ExactAmounts.invoice(List.of(line("0.10","0","0","0.00"),line("0.20","0","0","0.00")));
        assertEquals(d("0.30"),decimals.totalPayable());
        var vat=ExactAmounts.invoice(List.of(line("10.00","4","15","1.50"),line("20.00","4","15","3.00")));
        assertEquals(d("4.50"),vat.taxes().getFirst().amount());assertEquals(d("34.50"),vat.totalPayable());
        var mixed=ExactAmounts.invoice(List.of(line("100.00","4","15","15.00"),line("50.00","0","0","0.00")));
        assertEquals(2,mixed.taxes().size());assertEquals(d("165.00"),mixed.totalPayable());
    }

    @Test
    void precisionRoundingAndSuppliedValues() {
        var rounded=ExactAmounts.calculateLine(new ExactAmounts.Line(d("1.000000"),d("1.005000"),d("0.00"),
            List.of(tax("4","15","1.01","0.15"))),"lines[0]");
        assertEquals(d("1.01"),rounded.net());assertEquals(d("0.15"),rounded.taxes().getFirst().amount());
        var fail=assertThrows(UseCaseFailure.class,()->FiscalValidation.validated(()->ExactAmounts.invoice(List.of(
            new ExactAmounts.Line(d("1"),d("10"),d("10.01"),List.of(tax("0","0","0","0")))))));
        assertEquals("FISCAL_VALIDATION_FAILED",fail.code());assertEquals("lines[0].discount",fail.errors().getFirst().field());
        assertThrows(FieldViolation.class,()->ExactAmounts.invoice(List.of(line("10.00","4","15","1.49"))));
        assertThrows(FieldViolation.class,()->ExactAmounts.calculateLine(new ExactAmounts.Line(d("1"),d("0.1234567"),d("0"),
                List.of(tax("0","0","0.12","0"))),"line"));
        assertThrows(FieldViolation.class,()->ExactAmounts.requirePaymentsMatch(d("24.00"),List.of(d("23.99"))));
        ExactAmounts.requirePaymentsMatch(d("24.00"),List.of(d("20.00"),d("4.00")));
    }

    @Test
    void distinctCreditDebitAndWithheldValues() {
        assertEquals(d("24.00"),ExactAmounts.credit(List.of(new ExactAmounts.Line(d("2"),d("12.50"),d("1.00"),
            List.of(tax("0","0","24.00","0"))))).creditAdjustment());
        assertEquals(d("34.50"),ExactAmounts.debit(List.of(d("10"),d("20")),List.of(tax("4","15","30","4.50"))).debitTotal());
        var withheld=ExactAmounts.withholding(List.of(new ExactAmounts.WithholdingInput(
            new ExactAmounts.Rate("2","1",d("30"),"STANDARD"),d("10.00"),d("30"),d("3.00"))));
        assertEquals(d("3.00"),withheld.totalWithheld());
    }
}
