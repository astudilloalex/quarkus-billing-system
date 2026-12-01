package com.astudillo.billing.certificate.adapter.persistence;

import com.astudillo.billing.certificate.application.ProtectedCertificate;
import com.astudillo.billing.certificate.domain.CertificateMetadata;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="signing_certificates",schema="billing")
public class CertificateEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="issuer_id",updatable=false) public UUID issuerId;
    public boolean active;
    @Column(updatable=false) public String subject;
    @Column(name="serial_number",updatable=false) public String serialNumber;
    @Column(name="valid_from",updatable=false) public Instant validFrom;
    @Column(name="valid_until",updatable=false) public Instant validUntil;
    @Column(name="sha256_fingerprint",updatable=false) public String sha256Fingerprint;
    @Column(updatable=false) public byte[] nonce;
    @Column(updatable=false) public byte[] ciphertext;

    protected CertificateEntity() {}
    CertificateEntity(ProtectedCertificate value) {
        var m=value.metadata(); id=m.id(); tenantId=value.tenantId(); issuerId=m.issuerId();
        active=m.active(); subject=m.subject(); serialNumber=m.serialNumber(); validFrom=m.validFrom();
        validUntil=m.validUntil(); sha256Fingerprint=m.sha256Fingerprint(); nonce=value.nonce(); ciphertext=value.ciphertext();
    }
    CertificateMetadata metadata() {
        return new CertificateMetadata(id,issuerId,active,subject,serialNumber,validFrom,validUntil,sha256Fingerprint);
    }
    ProtectedCertificate protectedValue() {
        return new ProtectedCertificate(tenantId,metadata(),nonce,ciphertext);
    }
}
