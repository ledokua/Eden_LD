package net.ledok.eden_ld.chat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class UkrainianLettersTest {

    @Test
    void swapsRussianOnlyLetters() {
        assertEquals("Ці, Їжик, Єто", UkrainianLetters.apply("Цы, Ёжик, Это"));
        assertEquals("ІЇЄ ії є", UkrainianLetters.apply("ЫЁЭ ыё э"));
    }

    @Test
    void leavesOtherTextAlone() {
        String text = "Привіт, hello! ъ стає ъ";
        assertSame(text, UkrainianLetters.apply(text));
    }
}
