package com.astudillo.billing.withholding.application;

import com.astudillo.billing.catalog.domain.CatalogEntry;
import com.astudillo.billing.fiscal.application.FiscalFields;
import com.astudillo.billing.issuer.domain.Issuer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Set;

/** Resolve the dated ATS row before comparing the percentage submitted by the caller. */
final class IncomeWithholdingRules {
    private IncomeWithholdingRules() {}

    static boolean dividend(String code) {
        return Set.of("325", "3250", "326", "327", "328", "329", "331",
                "504", "504A", "504B", "504C", "504D", "504E", "504F").contains(code);
    }

    static BigDecimal rate(CatalogEntry entry, FiscalFields row, Issuer issuer, String sourceType,
                           String support, String recipient, ForeignPayment foreign, LocalDate eventDate) {
        String code = entry.code();
        if ((foreign == null) != entry.classification().equals("RESIDENT"))
            throw row.invalid("withholdingCode", "The concept does not match the payment residence.");
        boolean statutoryAgent = foreign != null || sourceType.equals("03") || dividend(code)
                || Set.of("333","334","338").contains(code);
        if (!statutoryAgent && blank(issuer.withholdingAgentCode()) && blank(issuer.specialTaxpayerNumber()))
            throw row.invalid("taxTypeCode", "The issuer must be a configured withholding agent for this payment.");
        if (support.equals("14") && !Set.of("310","332C","332D","332E").contains(code))
            throw row.invalid("withholdingCode","Transport support requires a transport concept.");
        if (dividend(code) != support.equals("10"))
            throw row.invalid("withholdingCode", "Dividend distributions require dividend support.");
        if (code.equals("311") && !sourceType.equals("03"))
            throw row.invalid("withholdingCode", "This concept requires a purchase settlement.");
        if (Set.of("303","304","304A","304C","304D","307","327").contains(code) && !"INDIVIDUAL".equals(recipient))
            throw row.invalid("withholdingCode", "This concept requires an individual recipient.");
        if (Set.of("303A","328","3482").contains(code) && !"ENTITY".equals(recipient))
            throw row.invalid("withholdingCode", "This concept requires a corporate recipient.");
        if (code.equals("329") && !"TRUST".equals(recipient))
            throw row.invalid("withholdingCode", "This concept requires a resident trust.");
        if (code.equals("340"))
            throw row.invalid("withholdingCode", "Banana export settlement requires an export-specific assessment.");
        boolean transport = (code.equals("310") || code.equals("332E")) && entry.percentage() == null;
        if (transport != row.present("transportScenario"))
            throw row.invalid("transportScenario", "Supply the transport scenario only for a conditional transport rate.");

        if (row.present("ownershipDisclosureFailure") && !Set.of("326","327").contains(code))
            throw row.invalid("ownershipDisclosureFailure", "This field applies to a conditional domestic dividend.");
        if (code.equals("338")) {
            if (!row.present("banana")) throw row.invalid("banana","Certified production details are required.");
            return BigDecimal.ONE;
        }
        if (transport) return transport(row, code, eventDate);
        if (foreign != null) return foreignRate(entry, row, foreign);
        if (entry.percentage() != null) return entry.percentage();
        if (Set.of("326", "327").contains(code))
            return allowed(entry, row, ForeignPayment.requiredFlag(row, "ownershipDisclosureFailure") ? 14 : 12);
        throw row.invalid("withholdingCode", "This ATS concept needs an additional taxpayer-specific assessment.");
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static BigDecimal transport(FiscalFields row, String code, LocalDate eventDate) {
        String scenario = row.text("transportScenario", 42);
        boolean legacy = scenario.startsWith("TRANSITION_");
        if (legacy && eventDate.isAfter(LocalDate.of(2026,12,31)))
            throw row.invalid("transportScenario", "The transitional invoicing arrangement ended in 2026.");
        if (code.equals("310")) {
            if (scenario.equals("CUSTOMER_MEMBER_VEHICLE")) return BigDecimal.ZERO;
            if (Set.of("CUSTOMER_OPERATOR_VEHICLE", "TRANSITION_CUSTOMER_MEMBER", "ORDINARY_TRANSPORT").contains(scenario))
                return BigDecimal.ONE;
        } else {
            if (scenario.equals("OPERATOR_PAYS_MEMBER")) return BigDecimal.ONE;
            if (scenario.equals("TRANSITION_OPERATOR_PAYS_MEMBER")) return BigDecimal.ZERO;
        }
        throw row.invalid("transportScenario", "The transport scenario does not match the withholding concept.");
    }

    private static BigDecimal foreignRate(CatalogEntry entry, FiscalFields row, ForeignPayment foreign) {
        String code = entry.code();
        if (foreign.treaty()) {
            if (!foreign.country().equals("331"))
                throw row.invalid("withholdingCode", "No applicable treaty schedule is configured for this country.");
            int ordinary;
            boolean distribution = code.equals("504");
            if (distribution) ordinary = 5;
            else if (Set.of("505","509","509A").contains(code)) ordinary = 10;
            else throw row.invalid("withholdingCode", "This treaty article and concept combination is unsupported.");
            return allowed(entry, row, foreign.isdApplies() ? (distribution ? 3 : 8) : ordinary);
        }
        boolean haven = !foreign.regime().equals("01");
        if (Set.of("504C","504D","504F","504H","504J").contains(code) && !haven
                || Set.of("504E","504G","504I").contains(code) && haven)
            throw row.invalid("withholdingCode","The selected nonresident concept conflicts with the reported regime.");
        if (!foreign.subjectToTax()) {
            if (entry.percentage() != null && entry.percentage().signum() == 0
                    || Set.of("503","505A","505B","505C","520B","520D","520F","520G","523A").contains(code))
                return allowed(entry, row, 0);
            throw row.invalid("withholdingCode", "No domestic-law exemption is configured for this concept.");
        }
        if (entry.percentage() != null) {
            if (entry.percentage().signum() == 0) throw row.invalid("withholdingCode", "The concept is exempt.");
            return entry.percentage();
        }
        if (dividend(code)) {
            int rate = switch (code) {
                case "504" -> 10;
                case "504A" -> 12;
                case "504B","504C","504D" -> 14;
                default -> throw row.invalid("withholdingCode", "Unverified foreign dividend treatment.");
            };
            return allowed(entry, row, rate);
        }
        if (code.equals("521")) {
            if ("1,10".equals(entry.rateOptions())) throw row.invalid("withholdingCode", "This period requires a separate capital gain assessment.");
            return allowed(entry, row, 10);
        }
        return allowed(entry, row, foreign.regime().equals("01") ? 25 : 37);
    }

    private static BigDecimal allowed(CatalogEntry entry, FiscalFields row, int rate) {
        var expected = BigDecimal.valueOf(rate);
        if (entry.percentage() != null && expected.compareTo(entry.percentage()) == 0) return expected;
        if (entry.rateOptions() != null && Arrays.asList(entry.rateOptions().split(",")).contains(Integer.toString(rate))) return expected;
        throw row.invalid("withholdingCode", "The dated ATS schedule does not document this treatment.");
    }
}
