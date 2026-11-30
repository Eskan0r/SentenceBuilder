package com.team23.sentencebuilder.database;

import com.team23.sentencebuilder.io.ImportResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static com.team23.sentencebuilder.database.CorpusRepositoryTest.assertSameCounts;
import static com.team23.sentencebuilder.database.CorpusRepositoryTest.countsOf;
import static com.team23.sentencebuilder.database.StorageTest.importOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What happens to saves kept on this computer once a real MySQL answers
 * again. Skipped unless a throwaway database is named, exactly like
 * {@link CorpusRepositoryIntegrationTest}.
 */
@EnabledIfSystemProperty(named = "test.db.url", matches = ".+/\\w+_test(\\?.*)?",
        disabledReason = "needs -Dtest.db.url naming a throwaway database whose name ends in _test")
public class StorageIntegrationTest {
    private static final Instant IMPORTED_AT = Instant.parse("2026-11-28T20:15:30Z");

    @TempDir
    Path folder;

    private final CorpusRepository database = new CorpusRepository(CorpusRepositoryIntegrationTest::open);

    @BeforeEach
    public void recreateTables() throws SQLException {
        CorpusRepositoryIntegrationTest.dropAndCreateTables();
    }

    @Test
    public void savesKeptOnThisComputerAreUploadedOnTheNextLoad() throws Exception {
        Storage offline = storageWithoutDatabase();
        offline.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));
        offline.saveCounts(countsOf(List.of("a", "dog")));
        offline.saveGeneratedSentence("The cat.", "WeightedRandomGenerator");

        Storage.Loaded loaded = storageWithDatabase().load();

        assertEquals(3, loaded.uploaded());
        assertTrue(loaded.skipped().isEmpty());
        assertSameCounts(countsOf(List.of("the", "cat"), List.of("a", "dog")), loaded.counts());
        assertEquals(List.of("pets.txt"), loaded.files().stream().map(ImportResult::fileName).toList());
        assertSameCounts(loaded.counts(), database.loadCounts());
        assertEquals(1, database.loadGeneratedSentences().size());
    }

    @Test
    public void uploadedSavesAreNoLongerKeptOnThisComputer() throws Exception {
        storageWithoutDatabase().saveCounts(countsOf(List.of("a", "dog")));

        storageWithDatabase().load();

        assertTrue(new PendingSaves(folder).all().isEmpty());
        assertEquals(0, storageWithDatabase().load().uploaded());
        assertSameCounts(countsOf(List.of("a", "dog")), database.loadCounts());
    }

    @Test
    public void uploadedSentenceKeepsTheTimeItWasGenerated() throws Exception {
        storageWithoutDatabase().saveGeneratedSentence("The cat.", "WeightedRandomGenerator");
        Instant generatedAt = new PendingSaves(folder).all().getFirst().sentence().generatedAt();

        storageWithDatabase().load();

        // the column keeps whole seconds
        Instant uploadedAs = database.loadGeneratedSentences().getFirst().generatedAt();
        assertTrue(Duration.between(generatedAt, uploadedAs).abs().compareTo(Duration.ofSeconds(1)) <= 0,
                generatedAt + " was uploaded as " + uploadedAs);
    }

    @Test
    public void keptImportWhoseNameIsAlreadyInTheDatabaseIsSkippedInsteadOfCountedTwice() throws Exception {
        database.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));
        storageWithoutDatabase().saveImport(countsOf(List.of("the", "dog")), importOf("pets.txt", IMPORTED_AT));

        Storage.Loaded loaded = storageWithDatabase().load();

        assertEquals(List.of("pets.txt"), loaded.skipped());
        assertEquals(0, loaded.uploaded());
        assertSameCounts(countsOf(List.of("the", "cat")), loaded.counts());
        assertTrue(new PendingSaves(folder).all().isEmpty());
    }

    @Test
    public void saveGoesToTheDatabaseAndNothingIsKeptHereWhileItAnswers() throws Exception {
        Storage storage = storageWithDatabase();

        storage.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));

        assertNull(storage.databaseProblem());
        assertTrue(new PendingSaves(folder).all().isEmpty());
        assertTrue(storage.isImported("pets.txt"));
    }

    @Test
    public void fileNameTheDatabaseRefusesIsNotKeptForLater() throws Exception {
        Storage storage = storageWithDatabase();
        storage.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));

        assertThrows(SQLIntegrityConstraintViolationException.class,
                () -> storage.saveImport(countsOf(List.of("the", "dog")), importOf("pets.txt", IMPORTED_AT)));

        assertNull(storage.databaseProblem());
        assertTrue(new PendingSaves(folder).all().isEmpty());
    }

    @Test
    public void clearEmptiesTheDatabaseWhileItAnswers() throws Exception {
        Storage storage = storageWithDatabase();
        storage.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));

        storage.clear();

        assertEquals(0, database.loadCounts().getWordCount());
        assertTrue(database.loadFiles().isEmpty());
    }

    private Storage storageWithDatabase() {
        return new Storage(database, new PendingSaves(folder));
    }

    private Storage storageWithoutDatabase() {
        CorpusRepository unreachable = new CorpusRepository(() -> {
            throw new SQLException("Communications link failure");
        });
        return new Storage(unreachable, new PendingSaves(folder));
    }
}
