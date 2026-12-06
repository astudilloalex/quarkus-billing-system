package com.astudillo.billing.certificate.adapter.crypto;

import com.astudillo.billing.certificate.domain.SigningIdentity;
import com.astudillo.billing.shared.application.UseCaseFailure;

import java.io.ByteArrayInputStream;
import java.security.*;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.util.*;

public final class Pkcs12Inspector {
    private Pkcs12Inspector() {}

    public static SigningIdentity parse(UUID id, byte[] bytes, char[] password, Clock clock) {
        KeyStore store;
        try {
            store = KeyStore.getInstance("PKCS12");
            store.load(new ByteArrayInputStream(bytes),password);
        } catch (Exception failure) {
            throw new UseCaseFailure(UseCaseFailure.Kind.VALIDATION,"CERTIFICATE_UNREADABLE",
                    "The certificate archive or password could not be read.");
        }
        List<SigningIdentity> candidates = new ArrayList<>();
        try {
            var aliases = store.aliases();
            while (aliases.hasMoreElements()) {
                String alias = aliases.nextElement();
                try {
                    if (!store.isKeyEntry(alias) || !(store.getKey(alias,password) instanceof PrivateKey key)
                            || !(store.getCertificate(alias) instanceof X509Certificate certificate)) continue;
                    certificate.checkValidity(Date.from(clock.instant()));
                    boolean[] usage = certificate.getKeyUsage();
                    if (usage != null && !(usage.length > 0 && usage[0]) && !(usage.length > 1 && usage[1])) continue;
                    if (matches(key,certificate)) candidates.add(new SigningIdentity(id,key,certificate));
                } catch (GeneralSecurityException unusable) {
                    // Invalid, expired or inaccessible candidate; do not log its material.
                }
            }
        } catch (GeneralSecurityException failure) {
            throw unusable();
        }
        if (candidates.size() != 1) throw unusable();
        return candidates.getFirst();
    }

    static String fingerprint(X509Certificate certificate) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded())); }
        catch (GeneralSecurityException failure) { throw unusable(); }
    }

    private static boolean matches(PrivateKey key, X509Certificate cert) throws GeneralSecurityException {
        String algorithm = switch (key.getAlgorithm()) {
            case "RSA" -> "SHA256withRSA";
            case "EC" -> "SHA256withECDSA";
            default -> null;
        };
        if (algorithm == null || !key.getAlgorithm().equalsIgnoreCase(cert.getPublicKey().getAlgorithm())) return false;
        byte[] challenge = "billing-signing-key-match".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Signature signature = Signature.getInstance(algorithm);
        signature.initSign(key); signature.update(challenge);
        byte[] result = signature.sign();
        signature.initVerify(cert.getPublicKey()); signature.update(challenge);
        return signature.verify(result);
    }

    private static UseCaseFailure unusable() {
        return new UseCaseFailure(UseCaseFailure.Kind.VALIDATION,"SIGNER_UNUSABLE",
                "Exactly one currently valid signing key with a matching leaf certificate is required.");
    }
}
