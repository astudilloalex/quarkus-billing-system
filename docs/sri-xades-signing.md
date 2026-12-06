# Fiscal XAdES-BES signing

## Source profile

The [official SRI offline technical sheet 2.34 (July 2026), section 6](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf#page=15)
and [Annex 14](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf#page=111)
specify the enveloped UTF-8 XAdES-BES 1.3.2 profile, RSA-SHA1 with a
2048-bit RSA credential, and signatures over the fiscal element, signed
properties, and certificate-bearing KeyInfo. The pinned
[reference signer](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/xml-signer.service.ts)
also uses RSA-SHA1, SHA-1, an enveloped fiscal reference, and canonicalization.

The official 2.34 PDF text was inspected on 2026-12-05: section 6.2,
Table 7, sections 6.4–6.8 and Annex 14 (pages 111–112) confirm the
implemented profile, including the three signed references and RSA-SHA1.
The original 142-page PDF SHA-256 is
`7333aebfbdf2cb3ba83f9fc67a7a7f0346ca59506480a260cc42f96dbdfc13c9`;
#13 pins the unchanged selected fiscal XSDs. No live authorization is claimed.

| Part | Selected identifier or value |
| --- | --- |
| XAdES namespace | `http://uri.etsi.org/01903/v1.3.2#` |
| SignedProperties reference Type | `http://uri.etsi.org/01903#SignedProperties` |
| Canonicalization | `http://www.w3.org/TR/2001/REC-xml-c14n-20010315` (inclusive, without comments) |
| Digest | `http://www.w3.org/2000/09/xmldsig#sha1` |
| Signature | `http://www.w3.org/2000/09/xmldsig#rsa-sha1` |
| Fiscal transform | `http://www.w3.org/2000/09/xmldsig#enveloped-signature`, then inclusive canonicalization |
| References | Fiscal root `#comprobante`, the generated SignedProperties ID, and generated KeyInfo ID |

The XAdES signed properties include the signing instant from the injected
clock, the digest and issuer/serial binding of the actual leaf certificate,
and the data-object reference and XML MIME type. The signed KeyInfo includes
the leaf X.509 certificate and RSA public value. Both the signed properties
and KeyInfo use explicit inclusive canonicalization (the same effective
canonicalization in the Annex 14 example). The raw XML fiscal element's
identifier and existing access key are unchanged; the new signature is
appended as its child without pretty-printing the signed bytes.

## Implementation and security boundary

The JDK Java XML Digital Signature API (JSR 105, `XMLSignatureFactory` DOM,
the built-in `XMLDSig` provider in Temurin Java 25.0.5.1) performs signatures,
digesting and canonicalization. XAdES property construction stays in the
dedicated adapter; cryptographic operations are not reimplemented.

SHA-1 is a legacy fiscal-profile compatibility requirement, not a general
security setting for other application features. The dedicated signing
context only allows three locally constructed, same-document reference URIs.
It uses a context-specific legacy XMLDSig setting; there is no JVM-wide
security-policy modification. The input parser disables DTD/external entity
access and rejects an invalid root, duplicate fiscal IDs or an existing
signature. The independent test verifier also confines legacy compatibility
to its local validation context. Tenant authentication, encryption-at-rest,
webhook signatures and unrelated security mechanisms do not use this profile.

The port accepts validated unsigned bytes from the XML adapter, the tenant,
issuer, and exact selected certificate version. The reactive repository
queries that active version in the same tenant/issuer scope. The encrypted
credential is unlocked per invocation (no global certificate or mutable
shared key cache). PKCS#12 decryption/decoding and the XML signature execute
on the Quarkus Vert.x worker boundary without an open database transaction.
The RSA leaf is checked for matching key, validity at the controlled signing
instant, key usage and minimum key size.

A selected version that has been deactivated or replaced cannot silently
fall back to a different certificate. If the document was already accepted,
the issuance workflow will preserve its previously stored signed bytes or
record a reviewable preparation failure. A new signature cannot reuse an
inactive version. Missing, expired, mismatched and unusable credentials
produce typed, sanitized errors; invalid XML is a different typed failure.
Only signed bytes, signer SHA-256 fingerprint and signing instant leave this
port. There is no signing HTTP endpoint.

## Local verification

```sh
./gradlew test --tests '*XadesBesEngineTest' --tests '*SigningAdapterTest' --console=plain
```

JDK `keytool` creates two disposable RSA PKCS#12 identities. Tests parse and
verify the serialized XML in a separate verifier, using the expected public
certificate and registering the three reference IDs. They check the
XAdES certificate digest/issuer/serial, signed KeyInfo, URI/algorithm
references, signer fingerprint and controlled signing instant; changing the
amount invalidates the signature. Concurrent requests are associated with
their own issuer credentials. Real PostgreSQL tests exercise exact version
and tenant scope, rotation, deactivation and missing credentials. No actual
issuer or government service is involved.

The actual scoped signer validates both complete synthetic invoices against
the original factura 1.1.0 schema before signing and validates the
serialized signatures afterward. It also signs and independently verifies
one complete fixture for each of the six original selected XSDs (including optional type 03), with
FULL_SCHEMA before and after signing. The synthetic fixture and signature
are offline evidence, not a government authorization.
