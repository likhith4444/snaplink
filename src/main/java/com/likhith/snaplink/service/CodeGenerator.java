package com.likhith.snaplink.service;

import java.security.SecureRandom;

import com.likhith.snaplink.config.AppProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Generates random Base62 short codes.
 *
 * <p>With 7 characters there are 62^7 (about 3.5 trillion) possible codes, so
 * collisions are rare; {@link UrlService} still retries on the off chance one occurs.
 * Random codes (unlike sequential IDs) also can't be enumerated by scraping.
 */
@Component
public class CodeGenerator {

    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private final SecureRandom random = new SecureRandom();
    private final int length;

    @Autowired
    public CodeGenerator(AppProperties properties) {
        this(properties.codeLength());
    }

    CodeGenerator(int length) {
        this.length = length;
    }

    public String generate() {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
