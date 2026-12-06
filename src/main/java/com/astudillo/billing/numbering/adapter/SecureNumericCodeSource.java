package com.astudillo.billing.numbering.adapter;

import com.astudillo.billing.numbering.application.NumericCodeSource;
import jakarta.enterprise.context.ApplicationScoped;
import java.security.SecureRandom;
import java.util.Locale;

@ApplicationScoped
public class SecureNumericCodeSource implements NumericCodeSource {
    private final SecureRandom random=new SecureRandom();
    @Override public String next() { return String.format(Locale.ROOT,"%08d",random.nextInt(100_000_000)); }
}
