package com.astudillo.billing.withholding.application;

import com.astudillo.billing.fiscal.application.FiscalFields;
import java.util.Map;
import static com.astudillo.billing.fiscal.application.FiscalFields.values;

/** Annex 10: the place of payment is independent of the party's ID type. */
record ForeignPayment(String regime, String country, boolean treaty, Boolean subjectToTax,
                      boolean preferential, String residenceCertificate, boolean isdApplies) {

    static ForeignPayment read(FiscalFields source, String location) {
        if ("01".equals(location)) {
            if (source.present("foreignPayment"))
                throw source.invalid("foreignPayment", "Foreign payment details require payment location 02.");
            return null;
        }
        if (!"02".equals(location) || !source.present("foreignPayment"))
            throw source.invalid("paymentLocationCode", "Nonresident payment requires foreign payment details.");
        var fields = source.object("foreignPayment").only("regimeCode", "countryCode", "treatyApplies",
                "subjectToIncomeWithholding", "preferentialRegime", "residenceCertificate", "isdApplies", "beneficialOwner");
        String regime = fields.code("regimeCode", "0[123]", 2);
        String country = fields.code("countryCode", "[0-9]{3,4}", 4);
        boolean treaty = requiredFlag(fields, "treatyApplies");
        boolean preferential = requiredFlag(fields, "preferentialRegime");
        boolean taxHavenOrPreferential = regime.equals("02") || regime.equals("03");
        if (preferential != taxHavenOrPreferential)
            throw fields.invalid("preferentialRegime", "Preferential regime must agree with the reported regime.");
        if (treaty && (!regime.equals("01") || fields.present("subjectToIncomeWithholding")))
            throw fields.invalid("treatyApplies", "Treaty treatment requires the general regime and replaces the domestic-law indicator.");
        if (!treaty && (fields.present("residenceCertificate") || fields.present("isdApplies") || fields.present("beneficialOwner")))
            throw fields.invalid("treatyApplies", "Treaty evidence requires treaty treatment.");
        if (treaty && !requiredFlag(fields,"beneficialOwner"))
            throw fields.invalid("beneficialOwner","The treaty profile requires a qualifying beneficial owner.");
        return new ForeignPayment(regime, country, treaty, treaty ? null : requiredFlag(fields, "subjectToIncomeWithholding"),
                preferential, treaty ? fields.text("residenceCertificate", 100) : null,
                treaty && requiredFlag(fields, "isdApplies"));
    }

    static boolean requiredFlag(FiscalFields fields, String key) {
        if (!fields.present(key)) throw fields.invalid(key, "An explicit boolean is required.");
        return fields.bool(key, false);
    }

    Map<String,Object> snapshot() {
        return values("regimeCode", regime, "countryCode", country, "treatyApplies", treaty,
                "subjectToIncomeWithholding", subjectToTax, "preferentialRegime", preferential,
                "residenceCertificate", residenceCertificate, "beneficialOwner", treaty ? true : null, "isdApplies", treaty ? isdApplies : null);
    }
}
