package io.kuul.core.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UserIdTest {

    @ParameterizedTest
    @ValueSource(
            strings = {"alice", "bob.smith", "u-1_2", "alice@example.com", "A", "key-1a2b3c4d"})
    void acceptsAllowedCharacters(String value) {
        assertThat(UserId.of(value).value()).isEqualTo(value);
    }

    @ParameterizedTest
    @ValueSource(strings = {".", "..", "a/b", "a\\b", "../etc", "a b", "名字", "a:b", ""})
    void rejectsUnsafeValues(String value) {
        assertThatThrownBy(() -> UserId.of(value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("user id");
    }

    @org.junit.jupiter.api.Test
    void rejectsNullAndOverlongValues() {
        assertThatThrownBy(() -> UserId.of(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(UserId.of("a".repeat(64)).value()).hasSize(64);
        assertThatThrownBy(() -> UserId.of("a".repeat(65)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
