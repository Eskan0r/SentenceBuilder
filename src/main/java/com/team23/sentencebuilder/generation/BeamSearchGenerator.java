package com.team23.sentencebuilder.generation;

import com.team23.sentencebuilder.logic.Boundary;
import com.team23.sentencebuilder.logic.CorpusCounts;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Beam search: keeps the top-k partial sentences by total log-probability and
 * returns the finished sentence with the best score.
 * <p>
 * Beam search alone is deterministic, so the first word is sampled by weight
 * (using the injected Random) and the search finds the most likely sentence
 * that opens with it.
 * <p>
 * Finished sentences are compared by their average log-probability per step
 * (length-normalized). Raw log-probabilities only go down as words are added,
 * so comparing them directly always picks the shortest sentence that can end
 * (e.g. "As it."). Partial sentences in one step all have the same length, so
 * the beam itself can still be pruned by raw log-probability.
 * <p>
 * A sentence never repeats a word pair, which stops the search from looping on
 * frequent phrases ("of the ... of the ...") to fill the length. Sentences that
 * reach Boundary.END are preferred over ones cut off by a dead end or the max
 * length; a cut-off one is only returned when no sentence could end.
 */
public class BeamSearchGenerator implements SentenceGenerator {
    public static final int DEFAULT_BEAM_WIDTH = 5;
    public static final int DEFAULT_MIN_LENGTH = 1;
    public static final int DEFAULT_MAX_LENGTH = 20;

    private final CorpusCounts counts;
    private final Random random;
    private final int beamWidth;
    private final int minLength;
    private final int maxLength;
    private TransitionTable table;

    /**
     * @param steps - transitions scored so far, counting the one from Boundary.START
     *                and, once ended, the one to Boundary.END
     */
    private record Beam(List<String> words, double logProbability, int steps) {
        double score() {
            return logProbability / steps;
        }

        Beam extend(String word, double stepLogProbability) {
            List<String> longer = new ArrayList<>(words);
            longer.add(word);
            return new Beam(longer, logProbability + stepLogProbability, steps + 1);
        }

        Beam end(double stepLogProbability) {
            return new Beam(words, logProbability + stepLogProbability, steps + 1);
        }

        /** Whether adding the word would repeat a word pair already in the sentence. */
        boolean repeatsPair(String next) {
            String last = words.getLast();
            for (int i = 0; i + 1 < words.size(); i++) {
                if (words.get(i).equals(last) && words.get(i + 1).equals(next)) {
                    return true;
                }
            }
            return false;
        }
    }

    public BeamSearchGenerator(CorpusCounts counts, Random random) {
        this(counts, random, DEFAULT_BEAM_WIDTH, DEFAULT_MAX_LENGTH);
    }

    public BeamSearchGenerator(CorpusCounts counts, Random random, int beamWidth, int maxLength) {
        this(counts, random, beamWidth, DEFAULT_MIN_LENGTH, maxLength);
    }

    /**
     * @param minLength - fewest words before the sentence may end; a dead end can still stop it sooner
     */
    public BeamSearchGenerator(CorpusCounts counts, Random random, int beamWidth, int minLength, int maxLength) {
        if (beamWidth < 1 || minLength < 1 || maxLength < 1) {
            throw new IllegalArgumentException("beamWidth, minLength and maxLength must be at least 1");
        }
        if (minLength > maxLength) {
            throw new IllegalArgumentException("minLength cannot be more than maxLength");
        }
        this.counts = counts;
        this.random = random;
        this.beamWidth = beamWidth;
        this.minLength = minLength;
        this.maxLength = maxLength;
    }

    /** The anchor is ignored. */
    @Override
    public List<String> generate(String anchor) {
        TransitionTable table = table();
        Map<String, Integer> starts = table.followers(Boundary.START);
        if (starts.isEmpty()) {
            return List.of();
        }

        String first = TransitionTable.pickWeighted(starts, random);
        if (first.equals(Boundary.END)) {
            return List.of();
        }
        double firstLogProbability = Math.log((double) starts.get(first) / TransitionTable.sum(starts));

        List<Beam> open = List.of(new Beam(List.of(first), firstLogProbability, 1));
        Beam bestEnded = null;
        Beam bestCutOff = null;

        while (!open.isEmpty()) {
            List<Beam> candidates = new ArrayList<>();

            for (Beam beam : open) {
                Map<String, Integer> followers = table.followers(beam.words().getLast());
                if (followers.isEmpty() || beam.words().size() >= maxLength) {
                    bestCutOff = better(bestCutOff, beam);
                    continue;
                }

                long total = TransitionTable.sum(followers);
                boolean extended = false;

                for (Map.Entry<String, Integer> follower : followers.entrySet()) {
                    String next = follower.getKey();
                    double step = Math.log((double) follower.getValue() / total);

                    if (next.equals(Boundary.END)) {
                        if (beam.words().size() >= minLength) {
                            bestEnded = better(bestEnded, beam.end(step));
                            extended = true;
                        }
                    } else if (!beam.repeatsPair(next)) {
                        candidates.add(beam.extend(next, step));
                        extended = true;
                    }
                }

                // every way on was blocked (too short to end, or only repeats): keep it as cut off
                if (!extended) {
                    bestCutOff = better(bestCutOff, beam);
                }
            }

            open = candidates.stream()
                    .sorted(Comparator.comparingDouble(Beam::logProbability).reversed())
                    .limit(beamWidth)
                    .toList();
        }
        return (bestEnded != null ? bestEnded : bestCutOff).words();
    }

    private static Beam better(Beam current, Beam candidate) {
        if (current == null || candidate.score() > current.score()) {
            return candidate;
        }
        return current;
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
