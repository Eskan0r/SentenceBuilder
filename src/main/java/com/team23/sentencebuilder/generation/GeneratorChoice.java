package com.team23.sentencebuilder.generation;

import com.team23.sentencebuilder.logic.CorpusCounts;

import java.util.Random;

/**
 * The generators the UI offers, with the name shown in its drop-downs. Shared by
 * the Generate Sentence and Batch Generate tabs so both build them the same way.
 */
public enum GeneratorChoice {
    WEIGHTED("Weighted random"),
    BEAM("Beam search"),
    ANCHOR("Anchor word");

    private final String label;

    GeneratorChoice(String label) {
        this.label = label;
    }

    /**
     * @param minLength - fewest words a sentence should have (a dead end can still stop it sooner)
     * @param maxLength - most words a sentence can have
     */
    public SentenceGenerator create(CorpusCounts counts, Random random, int minLength, int maxLength) {
        return switch (this) {
            case WEIGHTED -> new WeightedRandomGenerator(counts, random, minLength, maxLength);
            case BEAM -> new BeamSearchGenerator(counts, random, BeamSearchGenerator.DEFAULT_BEAM_WIDTH,
                    minLength, maxLength);
            case ANCHOR -> new AnchorWordGenerator(counts, random, minLength, maxLength);
        };
    }

    /** The default lengths, as the Generate Sentence tab uses them. */
    public SentenceGenerator create(CorpusCounts counts, Random random) {
        return create(counts, random, 1, 20);
    }

    /** Shown in the drop-down. */
    @Override
    public String toString() {
        return label;
    }
}
