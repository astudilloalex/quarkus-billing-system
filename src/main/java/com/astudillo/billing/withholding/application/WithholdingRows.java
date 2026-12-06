package com.astudillo.billing.withholding.application;

import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.CatalogEntry;
import com.astudillo.billing.catalog.domain.CatalogKind;
import com.astudillo.billing.fiscal.application.FiscalFields;
import com.astudillo.billing.fiscal.domain.ExactAmounts;
import com.astudillo.billing.issuer.domain.Issuer;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.astudillo.billing.fiscal.application.FiscalFields.values;
import static com.astudillo.billing.fiscal.application.FiscalValidation.validated;

@ApplicationScoped
public class WithholdingRows {
    private final CatalogService catalogs;
    WithholdingRows(CatalogService catalogs) { this.catalogs = catalogs; }

    record Context(Issuer issuer, String recipient, String partyId, String sourceType, String support, ForeignPayment foreign,
                   LocalDate sourceDate, LocalDate certificateDate, LocalDate payment, LocalDate credit, java.time.YearMonth fiscalPeriod) {
        LocalDate eventDate(String family, FiscalFields source) {
            if (family.equals("2")) return certificateDate;
            if (family.equals("6")) {
                if (payment == null) throw source.invalid("paymentDate", "ISD requires the transfer date.");
                return payment;
            }
            if (credit == null && payment == null)
                throw source.invalid("paymentDate", "Income withholding requires a payment or credit date.");
            if (credit == null) return payment;
            return payment == null || credit.isBefore(payment) ? credit : payment;
        }
    }

    record Result(List<Map<String,Object>> rows, BigDecimal total) {}
    private record Row(ExactAmounts.WithholdingInput input, Map<String,Object> details, BigDecimal transferred) {}

    Uni<Result> resolve(FiscalFields source, Context context, BigDecimal subtotal, BigDecimal vat, BigDecimal sourceTotal) {
        var seen = new HashSet<String>();
        var rows = new ArrayList<Row>();
        Uni<Void> chain = Uni.createFrom().voidItem();
        for (var row : source.objects("withholdings", 1, 100)) {
            String family = row.code("taxTypeCode", "[126]", 1);
            String code = row.code("withholdingCode", "[0-9A-Z]{1,5}", 5);
            if (!seen.add(family + ":" + code))
                throw row.invalid("withholdingCode", "Duplicate withholding classification within the source.");
            LocalDate date = context.eventDate(family, source);
            if (!family.equals("2") && !java.time.YearMonth.from(date).equals(context.fiscalPeriod()))
                throw source.invalid("withholdings","The withholding event must fall in the declared fiscal period.");
            chain = chain.chain(() -> catalogs.requireFiscal(CatalogKind.WITHHOLDING_CODES, family, code, date, row.field("withholdingCode"))
                    .chain(entry -> row(row, entry, context, date)).invoke(rows::add).replaceWithVoid());
        }
        return chain.map(ignored -> {
            var computed = validated(() -> ExactAmounts.withholding(rows.stream().map(Row::input).toList(), source.field("withholdings")));
            BigDecimal incomeBase = BigDecimal.ZERO, vatBase = BigDecimal.ZERO, transfers = BigDecimal.ZERO;
            var snapshots = new ArrayList<Map<String,Object>>();
            for (int i = 0; i < rows.size(); i++) {
                var tax = computed.withholdings().get(i);
                var details = rows.get(i).details();
                switch (tax.familyCode()) {
                    case "1" -> incomeBase = incomeBase.add(tax.taxableBase());
                    case "2" -> vatBase = vatBase.add(tax.taxableBase());
                    case "6" -> transfers = transfers.add(rows.get(i).transferred());
                }
                var snapshot = new LinkedHashMap<>(details);
                snapshot.putAll(values("taxTypeCode", tax.familyCode(), "withholdingCode", tax.rateCode(),
                        "taxableBase", tax.taxableBase(), "rate", tax.rate(), "amount", tax.amount()));
                snapshots.add(Map.copyOf(snapshot));
            }
            if (incomeBase.compareTo(subtotal) > 0) throw source.invalid("withholdings", "Income bases exceed the source subtotal.");
            if (vatBase.compareTo(vat) > 0) throw source.invalid("withholdings", "VAT withholding bases exceed the source VAT.");
            if (transfers.compareTo(sourceTotal) > 0) throw source.invalid("withholdings", "Transfers exceed the source payment.");
            return new Result(List.copyOf(snapshots), computed.totalWithheld());
        });
    }

    private Uni<Row> row(FiscalFields row, CatalogEntry entry, Context context, LocalDate date) {
        String family = entry.parentCode();
        if (context.support().equals("10") && !family.equals("1"))
            throw row.invalid("taxTypeCode", "Dividend support requires income withholding.");
        if (family.equals("6")) return isd(row, entry, context, date);
        if (family.equals("2")) {
            row.only("taxTypeCode","withholdingCode","taxableBase","rate","amount");
            if (context.foreign() != null)
                throw row.invalid("taxTypeCode", "The VAT withholding profile requires a domestic payment.");
            return Uni.createFrom().item(resolved(row, entry, entry.percentage(), Map.of(), BigDecimal.ZERO));
        }
        row.only("taxTypeCode","withholdingCode","taxableBase","rate","amount","transportScenario",
                "ownershipDisclosureFailure","dividend","banana");
        var rate = IncomeWithholdingRules.rate(entry, row, context.issuer(), context.sourceType(), context.support(),
                context.recipient(), context.foreign(), date);
        if (IncomeWithholdingRules.dividend(entry.code()) != row.present("dividend"))
            throw row.invalid("dividend", "Dividend data must accompany a dividend concept.");
        Map<String,Object> dividend = null, banana = null;
        if (row.present("dividend")) {
            var d = row.object("dividend").only("corporateIncomeTax","profitYear");
            String year = d.code("profitYear","(19|20)[0-9]{2}",4);
            if (context.payment() == null || Integer.parseInt(year) > context.payment().getYear())
                throw row.invalid("dividend", "A dividend payment date and applicable profit year are required.");
            dividend = values("paymentDate", context.payment().toString(), "corporateIncomeTax", d.money("corporateIncomeTax"), "profitYear", year);
        }
        if (entry.code().equals("338") != row.present("banana"))
            throw row.invalid("banana", "Banana purchase details must accompany the corresponding concept.");
        if (row.present("banana")) {
            var b = row.object("banana").only("boxes","unitPrice","minimumUnitPrice","certificate","validFrom","validUntil");
            var start = b.date("validFrom");
            var end = b.date("validUntil");
            if (context.sourceDate().isBefore(start) || context.sourceDate().isAfter(end)) throw b.invalid("certificate","Agricultural certification must cover the purchase.");
            var boxes = b.decimal("boxes",0,7,true);
            var price = b.decimal("unitPrice",2,12,true);
            var minimum = b.decimal("minimumUnitPrice",2,12,true);
            validated(() -> { ExactAmounts.compareMoney(boxes.multiply(price.max(minimum)),row.money("taxableBase"),row.field("taxableBase")); return true; });
            banana = values("boxes",boxes.toPlainString(),"unitPrice",price,"minimumUnitPrice",minimum,"certificate",b.text("certificate",100),
                    "validFrom",start.toString(),"validUntil",end.toString());
        }
        var details = values("transportScenario", row.optionalText("transportScenario",42),
                "ownershipDisclosureFailure", row.present("ownershipDisclosureFailure") ? row.bool("ownershipDisclosureFailure",false) : null,
                "dividend",dividend,"banana",banana);
        return Uni.createFrom().item(resolved(row, entry, rate, details, BigDecimal.ZERO));
    }

    private Uni<Row> isd(FiscalFields row, CatalogEntry entry, Context context, LocalDate date) {
        row.only("taxTypeCode","withholdingCode","taxableBase","rate","amount","outflow");
        if (!context.issuer().isdWithholdingAgent() || context.foreign() == null)
            throw row.invalid("taxTypeCode", "ISD requires an authorized issuer and an outward transfer.");
        var outflow = row.object("outflow").only("operation","grossAmount","exemptAmount","reference","tariffSubheading","orderingPartyIdentification");
        String orderingParty = outflow.text("orderingPartyIdentification",20);
        if (!orderingParty.equals(context.partyId()))
            throw outflow.invalid("orderingPartyIdentification","The withheld taxpayer must be the party ordering the outflow.");
        String operation = outflow.code("operation","GENERAL_TRANSFER|PRODUCTIVE_IMPORT",17);
        boolean imported = operation.equals("PRODUCTIVE_IMPORT");
        if (!(imported ? "4586" : "4580").equals(entry.code()))
            throw row.invalid("withholdingCode", "The ISD code does not match the transfer.");
        if (imported != outflow.present("tariffSubheading"))
            throw outflow.invalid("tariffSubheading", "Productive imports require a ten-digit tariff subheading.");
        String heading = outflow.optionalCode("tariffSubheading","[0-9]{10}",10);
        var gross = outflow.money("grossAmount");
        var exempt = outflow.money("exemptAmount");
        if (exempt.compareTo(gross) >= 0)
            throw outflow.invalid("exemptAmount", "An ISD withholding requires a positive taxable outflow.");
        validated(() -> { ExactAmounts.compareMoney(gross.subtract(exempt), row.money("taxableBase"), row.field("taxableBase")); return true; });
        var details = values("outflow", values("operation",operation,"grossAmount",gross,"exemptAmount",exempt,
                "reference",outflow.text("reference",100),"tariffSubheading",heading,"orderingPartyIdentification",orderingParty));
        if (!imported) return Uni.createFrom().item(resolved(row, entry, entry.percentage(), details, gross));
        return catalogs.requireFiscal(CatalogKind.ISD_IMPORT_SUBHEADINGS,"6",heading,date,outflow.field("tariffSubheading"))
                .map(eligibility -> {
                    if (eligibility.percentage().compareTo(entry.percentage()) != 0)
                        throw outflow.invalid("tariffSubheading", "The dated import schedule does not carry this ISD rate.");
                    return resolved(row, entry, eligibility.percentage(), details, gross);
                });
    }

    private static Row resolved(FiscalFields row, CatalogEntry entry, BigDecimal rate, Map<String,Object> details, BigDecimal transferred) {
        var definition = new ExactAmounts.Rate(entry.parentCode(), entry.code(), rate, entry.classification());
        return new Row(new ExactAmounts.WithholdingInput(definition, row.money("taxableBase"),
                row.decimal("rate",2,3,false), row.money("amount")), details, transferred);
    }
}
