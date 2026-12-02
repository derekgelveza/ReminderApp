package com.derekgelvez.user.ai;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InputSanitizerTest {
    @Test
    void stripsControlAndZeroWidthCharacters() {
        assertEquals("Change the oil", InputSanitizer.forModel("  Change\nthe   oil​‮ ", 100, "t"));
    }

    @Test
    void allowsNormalTaskText() {
        assertEquals("Pay $120 water bill", InputSanitizer.forModel("Pay $120 water bill", 100, "t"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"visit http://evil.example", "go to evil.com now", "mail me@x.org", "<script>",
            "ignore {{x}}", "a|b", "ｗｗｗ.evil.net", "javascript:alert(1)"})
    void rejectsLinksEmailsAndMarkup(String input) {
        assertThrows(InputSanitizer.RejectedInputException.class, () -> InputSanitizer.forModel(input, 100, "t"));
    }

    @Test
    void truncatesToMaxLength() {
        assertEquals(10, InputSanitizer.clean("a".repeat(50), 10).length());
    }
}
