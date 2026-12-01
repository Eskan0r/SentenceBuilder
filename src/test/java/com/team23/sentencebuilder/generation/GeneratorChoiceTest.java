package com.team23.sentencebuilder.generation;

import com.team23.sentencebuilder.logic.CorpusCounts;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

public class GeneratorChoiceTest {
    @Test
    public void createsTheMatchingGenerator() {
        CorpusCounts counts = new CorpusCounts();
        Random random = new Random(1);

        assertInstanceOf(WeightedRandomGenerator.class, GeneratorChoice.WEIGHTED.create(counts, random, 2, 8));
        assertInstanceOf(BeamSearchGenerator.class, GeneratorChoice.BEAM.create(counts, random, 2, 8));
        assertInstanceOf(AnchorWordGenerator.class, GeneratorChoice.ANCHOR.create(counts, random, 2, 8));
    }

    @Test
    public void showsReadableNames() {
        assertEquals("Weighted random", GeneratorChoice.WEIGHTED.toString());
        assertEquals("Beam search", GeneratorChoice.BEAM.toString());
        assertEquals("Anchor word", GeneratorChoice.ANCHOR.toString());
    }
}
