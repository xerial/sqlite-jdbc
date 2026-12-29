package org.sqlite.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ResourceFinderTest {
    @Test
    void findsResourceRelativeToBootstrapClass() {
        assertThat(ResourceFinder.find(String.class, "String.class")).isNotNull();
    }

    @Test
    void returnsNullForMissingResourceRelativeToBootstrapClass() {
        assertThat(ResourceFinder.find(String.class, "absent-example.txt")).isNull();
    }
}
