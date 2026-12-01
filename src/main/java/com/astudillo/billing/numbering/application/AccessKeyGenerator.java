package com.astudillo.billing.numbering.application;

import com.astudillo.billing.numbering.domain.*;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.LocalDate;

@ApplicationScoped
public class AccessKeyGenerator {
    public record Generated(String accessKey,String numericCode) {}
    private final NumericCodeSource source;
    public AccessKeyGenerator(NumericCodeSource source) { this.source=source; }

    public Generated generate(LocalDate date,FiscalSeries series,int sequence) {
        return generate(date,series,sequence,source.next());
    }

    public Generated generate(LocalDate date,FiscalSeries series,int sequence,String savedNumericCode) {
        return new Generated(AccessKey.generate(date,series.documentType(),series.issuerTaxId(),series.environment(),
                series.establishmentCode(),series.emissionPointCode(),sequence,savedNumericCode),savedNumericCode);
    }
}
