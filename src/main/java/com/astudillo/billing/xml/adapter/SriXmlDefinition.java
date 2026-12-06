package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.application.FiscalXmlFailure;
import static com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.UNSUPPORTED_CONTRACT;

record SriXmlDefinition(DocumentType type,String root,String version,String infoElement) {
    static SriXmlDefinition select(DocumentType type,String version) {
        if(type==null) throw new FiscalXmlFailure(UNSUPPORTED_CONTRACT,"A supported fiscal document type is required.");
        var definition=switch(type) {
            case INVOICE -> new SriXmlDefinition(type,"factura","1.1.0","infoFactura");
            case PURCHASE_SETTLEMENT -> new SriXmlDefinition(type,"liquidacionCompra","1.1.0","infoLiquidacionCompra");
            case CREDIT_NOTE -> new SriXmlDefinition(type,"notaCredito","1.1.0","infoNotaCredito");
            case DEBIT_NOTE -> new SriXmlDefinition(type,"notaDebito","1.0.0","infoNotaDebito");
            case DISPATCH_GUIDE -> new SriXmlDefinition(type,"guiaRemision","1.1.0","infoGuiaRemision");
            case WITHHOLDING_CERTIFICATE -> new SriXmlDefinition(type,"comprobanteRetencion","2.0.0","infoCompRetencion");
        };
        if(!definition.version.equals(version))
            throw new FiscalXmlFailure(UNSUPPORTED_CONTRACT,"The selected XML version is not supported for this document type.");
        return definition;
    }
    String pinPrefix() {return "schema."+type.code()+"."+version+".";}
}
