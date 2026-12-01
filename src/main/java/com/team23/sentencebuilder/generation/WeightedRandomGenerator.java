package com.team23.sentencebuilder.generation;

import com.team23.sentencebuilder.logic.Boundary;
import com.team23.sentencebuilder.logic.CorpusCounts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Starts at Boundary.START and picks each next word with probability proportional
 * to how often it followed the current word, until Boundary.END is picked.
 * Stops early at a dead end or at the max length. Boundary.END is not picked
 * while the sentence is shorter than the min length, unless it is the only way on.
 */
public class WeightedRandomGenerator implements SentenceGenerator {
    public static final int DEFAULT_MIN_LENGTH = 1;
    public static final int DEFAULT_MAX_LENGTH = 20;

    private final CorpusCounts counts;
    private final Random random;
    private final int minLength;
    private final int maxLength;
    private TransitionTable table;

    public WeightedRandomGenerator(CorpusCounts counts, Random random) {
        this(counts, random, DEFAULT_MAX_LENGTH);
    }

    public WeightedRandomGenerator(CorpusCounts counts, Random random, int maxLength) {
        this(counts, random, DEFAULT_MIN_LENGTH, maxLength);
    }

    public WeightedRandomGenerator(CorpusCounts counts, Random random, int minLength, int maxLength) {
        TransitionTable.checkLengths(minLength, maxLength);
        this.counts = counts;
        this.random = random;
        this.minLength = minLength;
        this.maxLength = maxLength;
    }

    /** The anchor is ignored. */
    @Override
    public List<String> generate(String anchor) {
        TransitionTable table = table();
        List<String> sentence = new ArrayList<>();
        String current = Boundary.START;

        while (sentence.size() < maxLength) {
            Map<String, Integer> followers = table.followers(current);
            if (followers.isEmpty()) {
                break;
            }

            if (sentence.size() < minLength) {
                followers = TransitionTable.withoutEnd(followers);
            }
            String next = TransitionTable.pickWeighted(followers, random);
            if (next.equals(Boundary.END)) {
                break;
            }
            sentence.add(next);
            current = next;
        }
        return sentence;
    }

    /**
     * Built on the first generate and reused, so a batch does not rebuild it for
     * every sentence. Counts changed after that are not seen: make a new generator.
     */
    private TransitionTable table() {
        if (table == null) {
            table = new TransitionTable(counts);
        }
        return table;
    }
}
