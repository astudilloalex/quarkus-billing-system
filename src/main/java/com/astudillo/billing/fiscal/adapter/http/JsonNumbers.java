package com.astudillo.billing.fiscal.adapter.http;

import com.astudillo.billing.shared.application.UseCaseFailure;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;

public final class JsonNumbers {
    private JsonNumbers() {}
    public static BigDecimal decimal(JsonNode node,String field) {
        if(node==null || !(node.isIntegralNumber() || node.isBigDecimal()))
            throw UseCaseFailure.invalid(field,"A JSON numeric token is required.");
        return node.decimalValue();
    }
}
