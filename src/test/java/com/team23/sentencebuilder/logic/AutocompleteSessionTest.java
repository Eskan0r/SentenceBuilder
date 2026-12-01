package com.team23.sentencebuilder.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutocompleteSessionTest {
    private final AutocompleteSession session = new AutocompleteSession(100);

    @Test
    void waitsForACompleteWordAndKeepsTheDraft() {
        AutocompleteSession.Commit draft = session.commit("Th");
        assertEquals(0, draft.length());
        assertTrue(draft.counts().isEmpty());

        AutocompleteSession.Commit committed = session.commit("The ca");
        assertEquals(4, committed.length());
        assertEquals(Map.of("the", 1), committed.counts().getStarts());
        assertEquals(Map.of("the", Map.of("cat", 1)), session.commit("cat,").counts().getFollows());
    }

    @Test
    void learnsNewWordsAndNewPairsAndReinforcesExistingPairs() {
        CorpusCounts learned = new CorpusCounts();
        learned.addSentence(List.of("the", "cat", "sat"));
        learned.merge(session.commit("The cat purred. The cat purred. Novel ").counts());

        assertEquals(2, learned.getTotal().get("purred"));
        assertEquals(1, learned.getTotal().get("novel"));
        assertEquals(Map.of("cat", 3), learned.getFollows().get("the"));
        assertEquals(Map.of("sat", 1, "purred", 2), learned.getFollows().get("cat"));
        assertTrue(session.suggestions(learned).isEmpty());

        learned.merge(session.commit("word.").counts());
        assertEquals(Map.of("word", 1), learned.getFollows().get("novel"));
        assertEquals(1, learned.getEnds().get("word"));
    }

    @Test
    void commitsPastedTextUsingTheCorpusTokenizer() {
        String input = "Dr. Lee paid 3.50, then said “Don’t.” Next";
        AutocompleteSession.Commit committed = session.commit(input);

        assertEquals("Next", input.substring(committed.length()));
        assertEquals(Map.of("dr", 1), committed.counts().getStarts());
        assertEquals(Map.of("lee", 1), committed.counts().getFollows().get("dr"));
        assertEquals(Map.of("then", 1), committed.counts().getFollows().get("3.50"));
        assertEquals(Map.of("don't", 1), committed.counts().getEnds());
    }

    @Test
    void ranksSuggestionsAcrossStoredAndPendingCountsAndOmitsTheEndMarker() {
        CorpusCounts stored = new CorpusCounts();
        stored.addSentence(List.of("the", "dog"));
        stored.addSentence(List.of("the", "cat"));
        stored.addSentence(List.of("the"));
        CorpusCounts pending = session.commit("The dog. The ").counts();

        assertEquals(List.of("dog", "cat"), session.suggestions(stored, pending));
        CorpusCounts endOnly = session.commit(".").counts();
        assertEquals(Map.of("the", 1), endOnly.getEnds());
        assertEquals(List.of("the"), session.suggestions(stored, pending));
        assertTrue(session.commit(". ").counts().isEmpty());
    }

    @Test
    void treatsAnOversizedWordAsASentenceBreak() {
        CorpusCounts delta = session.commit("one " + "a".repeat(101) + " two ").counts();

        assertEquals(Map.of("one", 1, "two", 1), delta.getStarts());
        assertEquals(Map.of("one", 1), delta.getEnds());
        assertTrue(delta.getFollows().isEmpty());
    }
}
