package com.astudillo.billing.fiscal.domain;

import com.astudillo.billing.shared.domain.FieldViolation;
import java.math.*;
import java.util.*;

public final class ExactAmounts {
    private ExactAmounts() {}
    private static final BigDecimal ZERO=new BigDecimal("0.00");
    public record Rate(String familyCode,String rateCode,BigDecimal percentage,String classification) {}
    public record TaxInput(Rate definition,BigDecimal rate,BigDecimal taxableBase,BigDecimal amount) {}
    public record Line(BigDecimal quantity,BigDecimal unitPrice,BigDecimal discount,List<TaxInput> taxes) {
        public Line { taxes=List.copyOf(taxes); }
    }
    public record TaxSummary(String familyCode,String rateCode,BigDecimal rate,BigDecimal taxableBase,BigDecimal amount) {}
    public record LineAmounts(BigDecimal net,BigDecimal discount,List<TaxSummary> taxes) {
        public LineAmounts { taxes=List.copyOf(taxes); }
    }
    public record InvoiceTotals(List<LineAmounts> lines,BigDecimal subtotal,BigDecimal totalDiscount,
                                List<TaxSummary> taxes,BigDecimal totalPayable) {
        public InvoiceTotals { lines=List.copyOf(lines);taxes=List.copyOf(taxes); }
    }
    public record CreditTotals(List<LineAmounts> lines,BigDecimal subtotal,BigDecimal totalDiscount,
                               List<TaxSummary> taxes,BigDecimal creditAdjustment) {
        public CreditTotals { lines=List.copyOf(lines);taxes=List.copyOf(taxes); }
    }
    public record DebitTotals(BigDecimal reasonTotal,List<TaxSummary> taxes,BigDecimal debitTotal) {
        public DebitTotals { taxes=List.copyOf(taxes); }
    }
    public record WithholdingInput(Rate definition,BigDecimal taxableBase,BigDecimal rate,BigDecimal amount) {}
    public record WithheldTotals(List<TaxSummary> withholdings,BigDecimal totalWithheld) {
        public WithheldTotals { withholdings=List.copyOf(withholdings); }
    }
    private record Key(String family,String code) {}

    public static InvoiceTotals invoice(List<Line> lines) {
        if(lines==null || lines.isEmpty()) throw error("lines","At least one line is required.");
        List<LineAmounts> calculated=new ArrayList<>();
        Map<Key,TaxSummary> grouped=new LinkedHashMap<>();
        BigDecimal subtotal=ZERO,discount=ZERO,taxTotal=ZERO;
        for(int i=0;i<lines.size();i++) {
            var line=calculateLine(lines.get(i),"lines["+i+"]");
            calculated.add(line);subtotal=subtotal.add(line.net());discount=discount.add(line.discount());
            for(var tax:line.taxes()) { combine(grouped,tax);taxTotal=taxTotal.add(tax.amount()); }
        }
        return new InvoiceTotals(calculated,subtotal,discount,List.copyOf(grouped.values()),subtotal.add(taxTotal));
    }

    public static LineAmounts calculateLine(Line line,String field) {
        BigDecimal quantity=positive(line.quantity(),6,field+".quantity");
        BigDecimal unit=nonNegative(line.unitPrice(),6,field+".unitPrice");
        BigDecimal discount=money(line.discount(),field+".discount");
        BigDecimal gross=quantity.multiply(unit);
        if(discount.compareTo(gross)>0) throw error(field+".discount","Discount cannot exceed the gross line amount.");
        BigDecimal net=roundMoney(gross.subtract(discount));
        return new LineAmounts(net,discount,calculateTaxes(line.taxes(),net,field+".taxes"));
    }

    public static CreditTotals credit(List<Line> lines) {
        var values=invoice(lines);
        return new CreditTotals(values.lines(),values.subtotal(),values.totalDiscount(),values.taxes(),values.totalPayable());
    }

    public static DebitTotals debit(List<BigDecimal> reasons,List<TaxInput> taxes) {
        if(reasons==null || reasons.isEmpty()) throw error("reasons","At least one reason is required.");
        BigDecimal total=ZERO;
        for(int i=0;i<reasons.size();i++) total=total.add(money(reasons.get(i),"reasons["+i+"].amount"));
        var calculated=calculateTaxes(taxes,total,"taxes");
        return new DebitTotals(total,calculated,total.add(calculated.stream().map(TaxSummary::amount).reduce(ZERO,BigDecimal::add)));
    }

    // The initial supported sales rule is VAT-only. Tax-on-tax and variable/specific rates need an explicit fiscal rule.
    private static List<TaxSummary> calculateTaxes(List<TaxInput> inputs,BigDecimal base,String field) {
        if(inputs==null || inputs.isEmpty()) throw error(field,"At least one tax classification is required.");
        if(inputs.size()!=1) throw error(field,"Only one VAT classification per line or debit base is supported.");
        TaxInput input=inputs.getFirst();var rate=input.definition();String path=field+"[0]";
        BigDecimal expectedRate=vatRate(rate,path);
        return List.of(calculateTax(rate,expectedRate,base,input.rate(),input.taxableBase(),input.amount(),path));
    }

    /** Aggregate supporting-document VAT groups: each base counted once, total bases equal subtotal. */
    public static List<TaxSummary> supportingTaxes(List<TaxInput> inputs,BigDecimal subtotal,String field){
        if(inputs==null||inputs.isEmpty())throw error(field+".taxes","At least one source tax classification is required.");
        var results=new ArrayList<TaxSummary>();var seen=new HashSet<Key>();BigDecimal bases=ZERO;
        for(int i=0;i<inputs.size();i++){
            var input=inputs.get(i);var rate=input.definition();String path=field+".taxes["+i+"]";
            var expected=vatRate(rate,path);
            if(!seen.add(new Key(rate.familyCode(),rate.rateCode())))throw error(path+".rateCode","Duplicate source tax classification.");
            var base=money(input.taxableBase(),path+".taxableBase");
            results.add(calculateTax(rate,expected,base,input.rate(),base,input.amount(),path));bases=bases.add(base);
        }
        if(bases.compareTo(subtotal)!=0)throw error(field+".subtotal","Source tax bases must reconcile to the subtotal.");
        return List.copyOf(results);
    }

    private static BigDecimal vatRate(Rate rate,String path){
        if(rate==null||!"2".equals(rate.familyCode()))throw error(path+".taxCode","This tax family requires an unsupported calculation rule.");
        var expected=rate.percentage();
        if(expected==null){
            if(!Set.of("EXEMPT","OUT_OF_SCOPE").contains(rate.classification()))
                throw error(path+".rateCode","A variable or undefined rate requires a supported rule.");
            expected=BigDecimal.ZERO;
        }
        return expected;
    }

    public static WithheldTotals withholding(List<WithholdingInput> inputs) {return withholding(inputs,"withholdings");}
    public static WithheldTotals withholding(List<WithholdingInput> inputs,String field) {
        if(inputs==null || inputs.isEmpty()) throw error(field,"At least one withholding is required.");
        var results=new ArrayList<TaxSummary>();BigDecimal total=ZERO;
        for(int i=0;i<inputs.size();i++) {
            var in=inputs.get(i);String path=field+"["+i+"]";
            if(in.definition()==null || in.definition().percentage()==null)
                throw error(path+".withholdingCode","A documented fixed rate is required.");
            BigDecimal base=money(in.taxableBase(),path+".taxableBase");
            var result=calculateTax(in.definition(),in.definition().percentage(),base,in.rate(),base,in.amount(),path);
            results.add(result);total=total.add(result.amount());
        }
        return new WithheldTotals(results,total);
    }

    private static TaxSummary calculateTax(Rate definition,BigDecimal expectedRate,BigDecimal base,BigDecimal rate,
                                           BigDecimal suppliedBase,BigDecimal suppliedAmount,String path) {
        BigDecimal rateValue=nonNegative(rate,6,path+".rate");
        if(rateValue.compareTo(expectedRate)!=0) throw error(path+".rate","Rate does not match the selected fiscal code.");
        compareMoney(base,suppliedBase,path+".taxableBase");
        BigDecimal amount=roundMoney(base.multiply(expectedRate).movePointLeft(2));
        compareMoney(amount,suppliedAmount,path+".amount");
        return new TaxSummary(definition.familyCode(),definition.rateCode(),expectedRate,base,amount);
    }

    private static void combine(Map<Key,TaxSummary> grouped,TaxSummary tax) {
        grouped.merge(new Key(tax.familyCode(),tax.rateCode()),tax,(a,b)->{
            if(a.rate().compareTo(b.rate())!=0) throw error("taxes","Conflicting percentages for the same fiscal code.");
            return new TaxSummary(a.familyCode(),a.rateCode(),a.rate(),a.taxableBase().add(b.taxableBase()),a.amount().add(b.amount()));
        });
    }

    public static void requirePaymentsMatch(BigDecimal expected,List<BigDecimal> payments) {
        if(payments==null || payments.isEmpty()) throw error("payments","At least one payment is required.");
        BigDecimal total=ZERO;
        for(int i=0;i<payments.size();i++) total=total.add(money(payments.get(i),"payments["+i+"].amount"));
        if(total.compareTo(expected)!=0) throw error("payments","Payment amounts must equal the payable total.");
    }

    public static void compareMoney(BigDecimal expected,BigDecimal submitted,String field) {
        if(money(submitted,field).compareTo(expected)!=0) throw error(field,"Amount does not match the calculated value.");
    }

    public static BigDecimal money(BigDecimal value,String field) { return nonNegative(value,2,field).setScale(2); }
    private static BigDecimal positive(BigDecimal value,int precision,String field) {
        BigDecimal validated=nonNegative(value,precision,field);
        if(validated.signum()==0) throw error(field,"A positive value is required.");
        return validated;
    }
    private static BigDecimal nonNegative(BigDecimal value,int decimals,String field) {
        if(value==null || value.signum()<0) throw error(field,"A nonnegative decimal is required.");
        if(value.scale()>decimals) throw error(field,"At most "+decimals+" decimal places are allowed.");
        // Bound inputs before multiplication; actual schema-specific maximum length is checked by the XML adapter.
        if(value.precision()-(long)value.scale()>14) throw error(field,"Numeric field exceeds the supported width.");
        return value;
    }
    public static BigDecimal roundMoney(BigDecimal value) { return value.setScale(2,RoundingMode.HALF_UP); }
    private static FieldViolation error(String path,String message) { return new FieldViolation(path,message); }
}
