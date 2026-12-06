package com.astudillo.billing.shared.adapter.crypto;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;

/** Deployment-managed encryption key; callers supply nonces and domain-separated scope. */
@ApplicationScoped
public class ApplicationEncryption {
    private final SecretKeySpec key;
    public ApplicationEncryption(@ConfigProperty(name="billing.certificate.encryption-key") String encoded){
        byte[] raw;
        try{raw=Base64.getDecoder().decode(encoded);}
        catch(IllegalArgumentException failure){throw new IllegalStateException("Application encryption key must be Base64-encoded 32 bytes.");}
        try{
            if(raw.length!=32)throw new IllegalStateException("Application encryption key must contain 32 bytes.");
            key=new SecretKeySpec(raw,"AES");
        }finally{Arrays.fill(raw,(byte)0);}
    }
    public byte[] encrypt(byte[] nonce,String scope,byte[] clear)throws GeneralSecurityException{
        return cipher(Cipher.ENCRYPT_MODE,nonce,scope).doFinal(clear);
    }
    public byte[] decrypt(byte[] nonce,String scope,byte[] ciphertext)throws GeneralSecurityException{
        return cipher(Cipher.DECRYPT_MODE,nonce,scope).doFinal(ciphertext);
    }
    private Cipher cipher(int mode,byte[] nonce,String scope)throws GeneralSecurityException{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode,key,new GCMParameterSpec(128,nonce));
        cipher.updateAAD(scope.getBytes(StandardCharsets.US_ASCII));
        return cipher;
    }
}
