# SRI SOAP reception and authorization

## Contract sources and pinning status

- [Official SRI reception TEST WSDL](https://celcer.sri.gob.ec/comprobantes-electronicos-ws/RecepcionComprobantesOffline?wsdl).
- [Official SRI authorization TEST WSDL](https://celcer.sri.gob.ec/comprobantes-electronicos-ws/AutorizacionComprobantesOffline?wsdl).
- [SRI official offline technical documentation index](https://www.sri.gob.ec/facturacion-electronica).
- SRI's earlier [offline sheet, section 7.2.3](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/fbb05cf5-32f2-4cc3-bc8a-b539c9e0ed74/FICHA%2BTECNICA%2BCOMPROBANTES%2BELECTRO%EF%BF%BDNICOS%2Boffline.pdf#page=13)
  documents the reception operation, byte-array parameter, response namespace,
  and returned receipt messages. Its [section 7.4](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/bb08d848-0367-45c6-b3c0-65aa43e0fe1b/FICHA%20T%C3%89CNICA%20COMPROBANTES%20ELECTR%C3%93NICOS%20ESQUEMA%20OFF-LINE%20versi%C3%B3n%202%2012%20actualizada%20a%20Enero%202019.pdf#page=15)
  separates reception from later processing/authorization. The
  [authorization envelope shape](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/bb08d848-0367-45c6-b3c0-65aa43e0fe1b/FICHA%2BTECNICA%2BCOMPROBANTES%2BELECTR%EF%BF%BDNICOS%2BESQUEMA%2BOFFLINE%2Bversi%EF%BF%BDn%2B2%2B10%2B01122017.pdf#page=14)
  supplies the response wrappers and queried-key/record structure.
- [Pinned reference SOAP factory](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/sri-soap-factory.service.ts),
  [client](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/sri-soap.client.ts),
  and [response cases](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/sri-soap-client.spec.ts).

**Official WSDL retrieval is incomplete.** The two TEST WSDL GETs on
2026-12-05 returned HTTP 403 (curl exit 22). We do not have verified WSDL
bytes, import members, or SHA-256 values. No replacement WSDL is supplied.
The manually bound codec is exercised against local synthetic response
shapes; the production gateway returns `CONTRACT_UNAVAILABLE` without making
a request until both official WSDL contracts and their imports are verified.

To finish official pinning, download only the published TEST contract files
and their declared imports. Record the exact URLs, retrieval date, filenames,
and SHA-256 values; store original bytes under a stable classpath path under
`src/main/resources/sri/`. Set `reception.resource`,
`reception.sha256`, `authorization.resource`, and `authorization.sha256`
in `sri/wsdl-pins.properties`. For each explicitly pinned dependency,
list its ID in `imports`; set `import.<id>.from` to the importing resource's
classpath path, `import.<id>.system-id` to the exact declared location,
`import.<id>.resource` to the local dependency path and
`import.<id>.sha256` to its verified hash. The guard checks the import closure,
hashes, operation namespaces, declared SOAP actions, request argument types,
and response wrapper names without fetching anything at runtime. Confirm the
SOAP binding and update the codec if the original WSDL differs from the
synthetic source shapes. Add an offline test over the real pinned contracts
before this story is merged.

## Transport and data decisions

The Quarkus BOM manages Apache HttpClient **5.6.4**, used for one synchronous
HTTP POST on Quarkus' Vert.x worker boundary. No database transaction surrounds
the HTTP operation. Automatic retries and redirects are disabled explicitly;
a timeout, closed connection, SOAP fault, or malformed reply is returned to
the caller, not retried inside the transport.

| Operation | SOAP namespace | Input |
| --- | --- | --- |
| `validarComprobante` | `http://ec.gob.sri.ws.recepcion` | `xml`, Base64 of the exact stored signed bytes, encoded once |
| `autorizacionComprobante` | `http://ec.gob.sri.ws.autorizacion` | `claveAccesoComprobante`, the existing validated 49-digit key |

The selected issuer environment must match the environment digit in the
access key. Reception additionally parses the literal receipt header and
checks its key and environment against the selected document without changing
the transmitted bytes.

Receipt replies preserve `RECIBIDA` or `DEVUELTA` and every record/key and
message. Authorization replies preserve the queried key, declared record
count, all returned records, original statuses, optional number, the original
timestamp and its parsed offset value, original environment, messages and the
literal embedded receipt text. Each authorization artifact is a standalone
UTF-8 serialization of the **returned authorization element itself**, not a
reconstruction from the Java fields or the entire SOAP envelope; standalone
serialization may normalize XML syntax/namespace declarations, while the
embedded receipt text and all returned values are retained. The embedded
receipt's own fiscal key and environment are parsed separately. Unknown,
contradicted or incomplete evidence is not converted to a definitive denial.

A no-record reply is pending. `AUTORIZADO` and `NO AUTORIZADO` remain
distinct; `EN PROCESO` and `PPR` are pending and unknown status text is
retained explicitly. Record selection, fiscal finalization and scheduling
belong to #18/#19, not this adapter. Compared with the reference's first-record
selection and retry loop, this transport does not select one arbitrary
authorization or retry reception. An uncertain reception explicitly indicates
that transmission could already have happened; authorization never sends
reception. Clear pre-connection/invalid-request failures are distinguished
from possible transmission.

Requests and XML parsing use XML APIs, a bounded response body, namespace-aware
parsing without DTDs/external resources, and safe error categories. Transport
diagnostics contain no fiscal payload or arbitrary SOAP fault text.

## Configuration

| Variable | Default |
| --- | --- |
| `BILLING_SRI_RECEPTION_TEST_URL` | Official TEST reception endpoint, without `?wsdl` |
| `BILLING_SRI_RECEPTION_PRODUCTION_URL` | Official PRODUCTION reception endpoint |
| `BILLING_SRI_AUTHORIZATION_TEST_URL` | Official TEST authorization endpoint |
| `BILLING_SRI_AUTHORIZATION_PRODUCTION_URL` | Official PRODUCTION authorization endpoint |
| `BILLING_SRI_RECEPTION_CONNECT_TIMEOUT` | PT5S |
| `BILLING_SRI_RECEPTION_READ_TIMEOUT` | PT20S |
| `BILLING_SRI_AUTHORIZATION_CONNECT_TIMEOUT` | PT5S |
| `BILLING_SRI_AUTHORIZATION_READ_TIMEOUT` | PT20S |
| `BILLING_SRI_MAX_RESPONSE_BYTES` | 8388608 |

Addresses are trusted deployment configuration, not request fields. Use HTTPS
for real SRI calls; local fixtures override endpoints with loopback HTTP.
Connection deadlines include waiting for a connection from the bounded pool;
read deadlines bound waiting for response data. The transport does not load
WSDLs over the network and has no live acceptance test.

## Local proof

```sh
./gradlew test --tests '*SriSoapClientTest' --tests '*SoapContractPinsTest' --console=plain
```

The synthetic loopback SOAP responder verifies operation/parameter names,
environment routing, byte-for-byte single Base64 encoding, received and
returned messages from multiple records, zero results, authorization/rejection,
mixed results and mismatched identities, offset timestamps and accented
receipt text. Fault, malformed/unrecognized replies, bad status, read timeout,
dropped connection after receipt, redirects, and invalid local requests are
distinct. Request counters prove no implicit reception replay. The separate
test-only synthetic WSDL/import fixture tests the content-hash and binding
guard, not official WSDL validity. Final acceptance still requires the two
official local WSDLs and their imports.
