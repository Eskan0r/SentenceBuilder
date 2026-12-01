package com.team23.sentencebuilder.ui;

import com.team23.sentencebuilder.generation.AnchorWordGenerator;
import com.team23.sentencebuilder.generation.SentenceGenerator;
import com.team23.sentencebuilder.generation.WeightedRandomGenerator;
import com.team23.sentencebuilder.logic.CorpusCounts;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

public class BatchControllerTest {
    private static CorpusCounts sampleCounts() {
        CorpusCounts counts = new CorpusCounts();
        counts.addSentence(List.of("the", "cat", "sat", "on", "the", "mat"));
        counts.addSentence(List.of("the", "dog", "ran"));
        counts.addSentence(List.of("a", "cat", "ran", "home"));
        counts.addSentence(List.of("a", "dog", "sat", "on", "a", "log"));
        return counts;
    }

    @Test
    public void makesTheWantedNumberOfSentences() {
        SentenceGenerator generator = new WeightedRandomGenerator(sampleCounts(), new Random(3), 1, 20);
        List<String> sentences = BatchController.generateBatch(generator, null, 25, false, () -> false);

        assertEquals(25, sentences.size());
        for (String sentence : sentences) {
            assertTrue(Character.isUpperCase(sentence.charAt(0)));
            assertTrue(sentence.endsWith("."));
        }
    }

    @Test
    public void noRepeatsWhenDistinct() {
        SentenceGenerator generator = new WeightedRandomGenerator(sampleCounts(), new Random(3), 1, 20);
        List<String> sentences = BatchController.generateBatch(generator, null, 10, true, () -> false);

        assertEquals(sentences.size(), new HashSet<>(sentences).size());
    }

    @Test
    public void stopsWhenDistinctSentencesRunOut() {
        CorpusCounts counts = new CorpusCounts();
        counts.addSentence(List.of("only", "one"));
        SentenceGenerator generator = new WeightedRandomGenerator(counts, new Random(1), 1, 20);

        assertEquals(List.of("Only one."), BatchController.generateBatch(generator, null, 5, true, () -> false));
    }

    @Test
    public void emptyCountsGiveNoSentences() {
        SentenceGenerator generator = new WeightedRandomGenerator(new CorpusCounts(), new Random(1), 1, 20);
        assertTrue(BatchController.generateBatch(generator, null, 5, false, () -> false).isEmpty());
    }

    @Test
    public void stopsWhenCancelled() {
        SentenceGenerator generator = new WeightedRandomGenerator(sampleCounts(), new Random(1), 1, 20);
        assertTrue(BatchController.generateBatch(generator, null, 5, false, () -> true).isEmpty());
    }

    @Test
    public void anchorAppearsInEverySentence() {
        SentenceGenerator generator = new AnchorWordGenerator(sampleCounts(), new Random(2), 1, 20);
        for (String sentence : BatchController.generateBatch(generator, "cat", 8, false, () -> false)) {
            assertTrue(List.of(sentence.toLowerCase().replace(".", "").split(" ")).contains("cat"), sentence);
        }
    }

    @Test
    public void unknownAnchorIsRejected() {
        SentenceGenerator generator = new AnchorWordGenerator(sampleCounts(), new Random(2), 1, 20);
        assertThrows(IllegalArgumentException.class,
                () -> BatchController.generateBatch(generator, "zebra", 3, false, () -> false));
    }

    @Test
    public void statusSaysWhenFewerThanWanted() {
        assertEquals("Generated 3 sentences (only 3 different ones could be found). Saved to the database.",
                BatchController.describe(new BatchController.Outcome(3, 10, 3, false)));
        assertEquals("Generated 10 sentences.", BatchController.describe(new BatchController.Outcome(10, 10, 0, false)));
    }
}
