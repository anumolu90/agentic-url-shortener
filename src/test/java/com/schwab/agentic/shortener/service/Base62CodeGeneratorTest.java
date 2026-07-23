package com.schwab.agentic.shortener.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Base62CodeGeneratorTest {

    @Test
    void generatesDefaultLengthAlphanumericCode() {
        Base62CodeGenerator generator = new Base62CodeGenerator();
        String code = generator.generate();
        assertThat(code).hasSize(7);
        assertThat(code).matches("[0-9A-Za-z]{7}");
    }

    @Test
    void generatesRequestedLength() {
        Base62CodeGenerator generator = new Base62CodeGenerator();
        assertThat(generator.generate(12)).hasSize(12).matches("[0-9A-Za-z]{12}");
    }

    @Test
    void successiveCodesAreNotIdentical() {
        Base62CodeGenerator generator = new Base62CodeGenerator();
        String a = generator.generate();
        String b = generator.generate();
        assertThat(a).isNotEqualTo(b);
    }
}
