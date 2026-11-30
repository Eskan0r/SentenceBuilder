package com.team23.sentencebuilder.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class GenerateControllerTest {
    @Test
    public void sentenceIsCapitalizedSpacedAndEndsWithAPeriod() {
        assertEquals("The cat sat.", GenerateController.display(List.of("the", "cat", "sat")));
    }

    @Test
    public void accentedFirstLetterIsCapitalized() {
        assertEquals("Élan won.", GenerateController.display(List.of("élan", "won")));
    }
}
