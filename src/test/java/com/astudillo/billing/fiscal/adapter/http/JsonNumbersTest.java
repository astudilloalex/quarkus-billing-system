package com.astudillo.billing.fiscal.adapter.http;

import com.astudillo.billing.shared.application.UseCaseFailure;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class JsonNumbersTest {
    @Test
    void parsesExactTokenWithoutDoubleCoercion() throws Exception {
        var mapper=new ObjectMapper();new ExactDecimalJackson().customize(mapper);
        var json=mapper.readTree("{\"price\":12345678901.123456,\"scale\":1.230000,\"invalid\":\"12.50\"}");
        assertEquals(new BigDecimal("12345678901.123456"),JsonNumbers.decimal(json.get("price"),"price"));
        assertEquals(new BigDecimal("1.230000"),JsonNumbers.decimal(json.get("scale"),"scale"));
        assertThrows(UseCaseFailure.class,()->JsonNumbers.decimal(json.get("invalid"),"invalid"));
    }
}
