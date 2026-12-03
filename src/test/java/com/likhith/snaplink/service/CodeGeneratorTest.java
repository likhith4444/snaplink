package com.likhith.snaplink.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class CodeGeneratorTest {

    private final CodeGenerator generator = new CodeGenerator(7);

    @Test
    void generatesCodesOfConfiguredLengthFromBase62Alphabet() {
        String code = generator.generate();

        assertThat(code).hasSize(7);
        assertThat(code.chars()).allMatch(c -> CodeGenerator.ALPHABET.indexOf(c) >= 0);
    }

    @Test
    void codesAreEffectivelyUnique() {
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            codes.add(generator.generate());
        }
        assertThat(codes).hasSize(10_000);
    }
}
