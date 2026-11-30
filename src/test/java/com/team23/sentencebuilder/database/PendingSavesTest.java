package com.team23.sentencebuilder.database;

import com.team23.sentencebuilder.database.PendingSaves.Pending;
import com.team23.sentencebuilder.io.ImportResult;
import com.team23.sentencebuilder.logic.CorpusCounts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static com.team23.sentencebuilder.database.CorpusRepositoryTest.assertSameCounts;
import static com.team23.sentencebuilder.database.CorpusRepositoryTest.countsOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PendingSavesTest {
    private static final Instant SAVED_AT = Instant.parse("2026-11-28T20:15:30Z");

    @TempDir
    Path folder;

    @Test
    public void importIsReadBackAsItWasKept() throws IOException {
        PendingSaves kept = new PendingSaves(folder);
        ImportResult file = new ImportResult("pets.txt", "/books/pets.txt", 6, 2, 4, SAVED_AT);
        CorpusCounts counts = countsOf(List.of("the", "cat", "sat"), List.of("the", "dog"));

        kept.add(file, counts, null);

        Pending save = kept.all().getFirst();
        assertEquals(file, save.file());
        assertSameCounts(counts, save.counts());
        assertNull(save.sentence());
    }

    @Test
    public void generatedSentenceIsReadBackAsItWasKept() throws IOException {
        PendingSaves kept = new PendingSaves(folder);
        GeneratedSentence sentence =
                new GeneratedSentence("The cat sat.\nThen it left.", "BeamSearchGenerator", SAVED_AT);

        kept.add(null, new CorpusCounts(), sentence);

        Pending save = kept.all().getFirst();
        assertEquals(sentence, save.sentence());
        assertNull(save.file());
    }

    @Test
    public void nothingIsListedBeforeAnythingWasKept() throws IOException {
        PendingSaves kept = new PendingSaves(folder.resolve("not-created-yet"));

        assertTrue(kept.all().isEmpty());
    }

    @Test
    public void folderIsCreatedByTheFirstSave() throws IOException {
        PendingSaves kept = new PendingSaves(folder.resolve("not-created-yet"));

        kept.add(null, countsOf(List.of("a")), null);

        assertEquals(1, kept.all().size());
    }

    @Test
    public void removedSaveIsNoLongerListed() throws IOException {
        PendingSaves kept = new PendingSaves(folder);
        kept.add(null, countsOf(List.of("a")), null);
        kept.add(null, countsOf(List.of("b")), null);
        Pending first = kept.all().getFirst();

        kept.remove(first);

        List<Pending> left = kept.all();
        assertEquals(1, left.size());
        assertNotEquals(first.path(), left.getFirst().path());
    }

    @Test
    public void removingASaveThatIsAlreadyGoneIsNotAnError() throws IOException {
        PendingSaves kept = new PendingSaves(folder);
        kept.add(null, countsOf(List.of("a")), null);
        Pending save = kept.all().getFirst();
        kept.remove(save);

        kept.remove(save);

        assertTrue(kept.all().isEmpty());
    }

    @Test
    public void fileThatWasNeverFinishedIsIgnored() throws IOException {
        Files.writeString(folder.resolve("save123.tmp"), "half written");

        assertTrue(new PendingSaves(folder).all().isEmpty());
    }

    @Test
    public void unreadableSaveIsSetAsideAndTheRestAreStillRead() throws IOException {
        PendingSaves kept = new PendingSaves(folder);
        kept.add(null, countsOf(List.of("a")), null);
        // says an imported file follows, then stops
        Files.write(folder.resolve("cut-short.save"), new byte[] {1, 0});

        List<Pending> readable = kept.all();

        assertEquals(1, readable.size());
        assertEquals(1, kept.countSetAside());
        assertEquals(1, kept.all().size(), "the unreadable file was tried again");
    }

    @Test
    public void saveSetAsideIsNoLongerListedButStillCounted() throws IOException {
        PendingSaves kept = new PendingSaves(folder);
        kept.add(null, countsOf(List.of("a")), null);

        kept.setAside(kept.all().getFirst());

        assertTrue(kept.all().isEmpty());
        assertEquals(1, kept.countSetAside());
    }

    @Test
    public void saveThatCannotBeWrittenLeavesNothingBehind() throws IOException {
        PendingSaves kept = new PendingSaves(folder);
        CorpusCounts tooLongToWrite = new CorpusCounts();
        tooLongToWrite.addTransition("a".repeat(70_000), "b");

        assertThrows(IOException.class, () -> kept.add(null, tooLongToWrite, null));

        try (Stream<Path> left = Files.list(folder)) {
            assertEquals(List.of(), left.toList());
        }
    }
}
