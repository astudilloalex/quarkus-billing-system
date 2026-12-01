package com.astudillo.billing.numbering.domain;

import com.astudillo.billing.numbering.application.AccessKeyGenerator;
import com.astudillo.billing.shared.domain.*;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class AccessKeyTest {
    @Test
    void exactVectorAndCheckDigitEdges() {
        var series=new FiscalSeries(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
            "0990000000001","001","002",DocumentType.INVOICE,SriEnvironment.TEST);
        var generator=new AccessKeyGenerator(() -> "12345678");
        var key=generator.generate(LocalDate.parse("2026-02-07"),series,1);
        assertEquals("0702202601099000000000110010020000000011234567816",key.accessKey());
        assertTrue(AccessKey.valid(key.accessKey()));
        assertEquals(key,generator.generate(LocalDate.parse("2026-02-07"),series,1,key.numericCode()));
        assertFalse(AccessKey.valid(key.accessKey().substring(0,48)+"7"));
        assertFalse(AccessKey.valid("X"+key.accessKey().substring(1)));
        assertEquals(0,AccessKey.checkDigit("0".repeat(48)));
        assertEquals(1,AccessKey.checkDigit("0".repeat(47)+"6"));
        assertThrows(FieldViolation.class,()->AccessKey.generate(LocalDate.parse("2026-02-07"),DocumentType.INVOICE,
                series.issuerTaxId(),SriEnvironment.TEST,"1","002",1,"12345678"));
    }
}
