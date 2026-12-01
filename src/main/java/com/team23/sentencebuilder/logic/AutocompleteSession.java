package com.team23.sentencebuilder.logic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keeps the context of the current sentence and counts each committed word once. */
public final class AutocompleteSession {
    private static final Pattern WORD_DELIMITER = Pattern.compile("[\\s,]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final int SUGGESTION_LIMIT = 5;

    private final RegexTokenizer tokenizer = new RegexTokenizer();
    private final int maxWordLength;
    private String previousWord = Boundary.START;

    public record Commit(int length, CorpusCounts counts) {
    }

    public AutocompleteSession(int maxWordLength) {
        this.maxWordLength = maxWordLength;
    }

    /**
     * Consumes the prefix through the last delimiter and leaves any draft word
     * for the caller to keep in its input field. Delimiters inside a recognized
     * token (for example a pasted decimal) belong to the word.
     */
    public Commit commit(String input) {
        CorpusCounts delta = new CorpusCounts();
        List<String> words = new ArrayList<>();
        Matcher tokens = tokenizer.tokensIn(input);
        Matcher delimiters = WORD_DELIMITER.matcher(input);
        int tokenEnd = 0;
        int committedEnd = 0;

        while (tokens.find()) {
            int delimiterEnd = delimiterEnd(delimiters, tokenEnd, tokens.start());
            if (delimiterEnd > tokenEnd) {
                commitWords(words, delta);
                committedEnd = delimiterEnd;
            }

            String token = tokens.group();
            tokenEnd = tokens.end();
            if (RegexTokenizer.isEndPunctuation(token)) {
                commitWords(words, delta);
                if (!tokenizer.isAbbreviationPeriod(token, previousWord)) {
                    endSentence(delta);
                }
                committedEnd = tokenEnd;
            } else {
                words.add(tokenizer.normalize(token));
            }
        }

        int delimiterEnd = delimiterEnd(delimiters, tokenEnd, input.length());
        if (delimiterEnd > tokenEnd) {
            commitWords(words, delta);
            committedEnd = delimiterEnd;
        }
        return new Commit(committedEnd, delta);
    }

    /** Ranks observed followers, using sentence starts after terminal punctuation. */
    public List<String> suggestions(CorpusCounts... sources) {
        Map<String, Integer> ranked = new HashMap<>();
        for (CorpusCounts source : sources) {
            source.followers(previousWord).forEach((word, count) -> ranked.merge(word, count, Integer::sum));
        }
        ranked.remove(Boundary.END);

        return ranked.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(SUGGESTION_LIMIT)
                .map(Map.Entry::getKey)
                .toList();
    }

    public void reset() {
        previousWord = Boundary.START;
    }

    private static int delimiterEnd(Matcher delimiters, int start, int end) {
        int last = start;
        delimiters.region(start, end);
        while (delimiters.find()) {
            last = delimiters.end();
        }
        return last;
    }

    private void commitWords(List<String> words, CorpusCounts delta) {
        for (String word : words) {
            if (word.length() > maxWordLength) {
                endSentence(delta);
            } else {
                delta.addTransition(previousWord, word);
                previousWord = word;
            }
        }
        words.clear();
    }

    private void endSentence(CorpusCounts delta) {
        if (!previousWord.equals(Boundary.START)) {
            delta.addTransition(previousWord, Boundary.END);
            reset();
        }
    }
}
