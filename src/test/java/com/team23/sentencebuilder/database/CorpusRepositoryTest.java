package com.team23.sentencebuilder.database;

import com.team23.sentencebuilder.database.CorpusRepository.FollowCount;
import com.team23.sentencebuilder.database.CorpusRepository.WordCount;
import com.team23.sentencebuilder.logic.Boundary;
import com.team23.sentencebuilder.logic.CorpusCounts;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The parts of the repository that decide what gets stored, which need no
 * database to check.
 */
public class CorpusRepositoryTest {

    @Test
    public void wordRowCarriesTotalStartAndEndCounts() {
        CorpusCounts counts = countsOf(List.of("the", "cat", "sat"), List.of("the", "dog"));

        Map<String, WordCount> rows = byWord(CorpusRepository.wordRows(counts));

        assertEquals(4, rows.size());
        assertEquals(new WordCount("the", 2, 2, 0), rows.get("the"));
        assertEquals(new WordCount("sat", 1, 0, 1), rows.get("sat"));
    }

    @Test
    public void wordThatOnlyEndedASentenceStillGetsARow() {
        // what auto-complete saves when the user finishes a sentence: a step, but no new occurrence
        CorpusCounts sentenceEnd = new CorpusCounts();
        sentenceEnd.addTransition("cat", Boundary.END);

        List<WordCount> rows = CorpusRepository.wordRows(sentenceEnd);

        assertEquals(List.of(new WordCount("cat", 0, 0, 1)), rows);
    }

    @Test
    public void previousWordOfASingleStepStillGetsARow() {
        CorpusCounts typedStep = new CorpusCounts();
        typedStep.addTransition("the", "cat");

        Map<String, WordCount> rows = byWord(CorpusRepository.wordRows(typedStep));

        assertEquals(new WordCount("the", 0, 0, 0), rows.get("the"));
        assertEquals(new WordCount("cat", 1, 0, 0), rows.get("cat"));
    }

    @Test
    public void wordRowsComeInWordOrder() {
        CorpusCounts counts = countsOf(List.of("pear", "apple", "zebra", "mango", "kiwi", "fig", "date", "cherry"));

        List<String> words = CorpusRepository.wordRows(counts).stream().map(WordCount::word).toList();

        assertEquals(List.of("apple", "cherry", "date", "fig", "kiwi", "mango", "pear", "zebra"), words);
    }

    @Test
    public void followRowsComeInWordThenFollowingWordOrder() {
        CorpusCounts counts = countsOf(List.of("b", "z"), List.of("b", "a"), List.of("a", "c"), List.of("b", "a"));

        List<FollowCount> rows = CorpusRepository.followRows(counts);

        assertEquals(List.of(new FollowCount("a", "c", 1), new FollowCount("b", "a", 2),
                new FollowCount("b", "z", 1)), rows);
    }

    @Test
    public void countsWhoseWordsAllFitAreStoredUnchanged() {
        String longestThatFits = "a".repeat(SQLTables.MAX_WORD_LENGTH);
        CorpusCounts counts = countsOf(List.of("the", longestThatFits, "cat"), List.of("the", "dog"));

        CorpusCounts storable = CorpusRepository.storable(counts);

        assertSameCounts(counts, storable);
    }

    @Test
    public void wordLongerThanTheColumnIsStoredAsASentenceBreak() {
        String tooLong = "a".repeat(SQLTables.MAX_WORD_LENGTH + 1);
        CorpusCounts counts = countsOf(List.of("the", tooLong, "cat"), List.of(tooLong), List.of(tooLong, tooLong));

        CorpusCounts storable = CorpusRepository.storable(counts);

        assertSameCounts(countsOf(List.of("the"), List.of("cat")), storable);
    }

    @SafeVarargs
    static CorpusCounts countsOf(List<String>... sentences) {
        CorpusCounts counts = new CorpusCounts();
        for (List<String> sentence : sentences) {
            counts.addSentence(sentence);
        }
        return counts;
    }

    static void assertSameCounts(CorpusCounts expected, CorpusCounts actual) {
        assertEquals(expected.getTotal(), actual.getTotal(), "total counts");
        assertEquals(expected.getStarts(), actual.getStarts(), "sentence starts");
        assertEquals(expected.getEnds(), actual.getEnds(), "sentence ends");
        assertEquals(expected.getFollows(), actual.getFollows(), "follow counts");
        assertEquals(expected.getWordCount(), actual.getWordCount(), "word count");
    }

    private static Map<String, WordCount> byWord(List<WordCount> rows) {
        return rows.stream().collect(Collectors.toMap(WordCount::word, Function.identity()));
    }
}
