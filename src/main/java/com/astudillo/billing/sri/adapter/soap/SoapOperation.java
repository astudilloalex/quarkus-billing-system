package com.astudillo.billing.sri.adapter.soap;

import com.astudillo.billing.sri.application.SriGateway.Operation;

enum SoapOperation {
    RECEPTION(Operation.RECEPTION,"http://ec.gob.sri.ws.recepcion","validarComprobante",
            "xml","RespuestaRecepcionComprobante"),
    AUTHORIZATION(Operation.AUTHORIZATION,"http://ec.gob.sri.ws.autorizacion","autorizacionComprobante",
            "claveAccesoComprobante","RespuestaAutorizacionComprobante");

    final Operation operation;
    final String namespace,method,parameter,result;
    // SOAP 1.1 document/literal binding. The official WSDL pin check must
    // confirm this action before runtime requests are enabled.
    final String action="";

    SoapOperation(Operation operation,String namespace,String method,String parameter,String result) {
        this.operation=operation;this.namespace=namespace;this.method=method;this.parameter=parameter;this.result=result;
    }

    String responseMethod(){return method+"Response";}
}
