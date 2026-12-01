package com.astudillo.billing.fiscal.domain;

import com.astudillo.billing.shared.domain.*;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static com.astudillo.billing.fiscal.domain.FiscalIdentification.Party.*;
import static org.junit.jupiter.api.Assertions.*;

class FiscalIdentificationTest {
    @Test
    void validatesFormatRatherThanUnsupportedRucChecksum() {
        // Synthetic corporate RUC format which the upstream heuristic would reject.
        assertEquals("0190000000001",FiscalIdentification.validate("04","0190000000001",DocumentType.INVOICE,BUYER,"buyer").number());
        assertEquals("0000000001",FiscalIdentification.validate("05","0000000001",DocumentType.INVOICE,BUYER,"buyer").number());
        assertEquals("A000000123",FiscalIdentification.validate("06","A000000123",DocumentType.INVOICE,BUYER,"buyer").number());
        assertEquals("X0000000000000000001",FiscalIdentification.validate("08","X0000000000000000001",DocumentType.INVOICE,BUYER,"buyer").number());
        assertThrows(FieldViolation.class,()->FiscalIdentification.validate("08","X".repeat(21),DocumentType.INVOICE,BUYER,"buyer"));
        assertThrows(FieldViolation.class,()->FiscalIdentification.validate("04","190000000001",DocumentType.INVOICE,BUYER,"buyer"));
        assertThrows(FieldViolation.class,()->FiscalIdentification.validate("99","123",DocumentType.INVOICE,BUYER,"buyer"));
    }
    @Test
    void finalConsumerOnlyWherePermitted() {
        var finalConsumer=FiscalIdentification.validate("07","9999999999999",DocumentType.INVOICE,BUYER,"buyer");
        FiscalIdentification.validateFinalConsumerTotal(finalConsumer,new BigDecimal("50.00"),"buyer");
        assertThrows(FieldViolation.class,()->FiscalIdentification.validateFinalConsumerTotal(finalConsumer,new BigDecimal("50.01"),"buyer"));
        assertThrows(FieldViolation.class,()->FiscalIdentification.validate("07","9999999999999",DocumentType.CREDIT_NOTE,BUYER,"buyer"));
        assertThrows(FieldViolation.class,()->FiscalIdentification.validate("07","9999999999998",DocumentType.INVOICE,BUYER,"buyer"));
    }
}
