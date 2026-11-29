package com.team23.sentencebuilder.database;

import com.team23.sentencebuilder.io.ImportResult;
import com.team23.sentencebuilder.logic.CorpusCounts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.team23.sentencebuilder.database.CorpusRepositoryTest.assertSameCounts;
import static com.team23.sentencebuilder.database.CorpusRepositoryTest.countsOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What happens to saves while the database cannot be reached. A new Storage
 * over the same folder stands in for restarting the app.
 */
public class StorageTest {
    private static final Instant IMPORTED_AT = Instant.parse("2026-11-28T20:15:30Z");

    @TempDir
    Path folder;

    private int connectionAttempts;

    @Test
    public void importIsKeptOnThisComputerWhenTheDatabaseFails() throws Exception {
        Storage storage = storageWithoutDatabase();
        CorpusCounts counts = countsOf(List.of("the", "cat"));
        ImportResult file = importOf("pets.txt", IMPORTED_AT);

        CorpusCounts stored = storage.saveImport(counts, file);

        assertSameCounts(counts, stored);
        assertNotNull(storage.databaseProblem());
        Storage.Loaded afterRestart = storageWithoutDatabase().load();
        assertSameCounts(counts, afterRestart.counts());
        assertEquals(List.of(file), afterRestart.files());
    }

    @Test
    public void keptImportsAddUpAndAreListedNewestFirst() throws Exception {
        Storage storage = storageWithoutDatabase();
        storage.saveImport(countsOf(List.of("the", "cat")), importOf("older.txt", IMPORTED_AT));
        storage.saveImport(countsOf(List.of("the", "dog")), importOf("newer.txt", IMPORTED_AT.plusSeconds(60)));

        Storage.Loaded afterRestart = storageWithoutDatabase().load();

        assertSameCounts(countsOf(List.of("the", "cat"), List.of("the", "dog")), afterRestart.counts());
        assertEquals(List.of("newer.txt", "older.txt"),
                afterRestart.files().stream().map(ImportResult::fileName).toList());
    }

    @Test
    public void countsThatAreNotFromAFileAreKeptToo() throws Exception {
        CorpusCounts typed = countsOf(List.of("a", "dog"));

        storageWithoutDatabase().saveCounts(typed);

        Storage.Loaded afterRestart = storageWithoutDatabase().load();
        assertSameCounts(typed, afterRestart.counts());
        assertTrue(afterRestart.files().isEmpty());
    }

    @Test
    public void wordTooLongForTheDatabaseIsNotKeptHereEither() throws Exception {
        String tooLong = "a".repeat(SQLTables.MAX_WORD_LENGTH + 1);

        CorpusCounts stored = storageWithoutDatabase().saveCounts(countsOf(List.of("the", tooLong, "cat")));

        assertSameCounts(countsOf(List.of("the"), List.of("cat")), stored);
        assertSameCounts(stored, storageWithoutDatabase().load().counts());
    }

    @Test
    public void generatedSentencesAreKeptToo() throws Exception {
        Storage storage = storageWithoutDatabase();

        storage.saveGeneratedSentence("The cat sat.", "WeightedRandomGenerator");
        storage.saveGeneratedSentence("The dog ran.", "BeamSearchGenerator");

        Set<String> afterRestart = storageWithoutDatabase().loadGeneratedSentences().stream()
                .map(sentence -> sentence.sentence() + " by " + sentence.generator())
                .collect(Collectors.toSet());
        assertEquals(Set.of("The cat sat. by WeightedRandomGenerator", "The dog ran. by BeamSearchGenerator"),
                afterRestart);
    }

    @Test
    public void databaseIsNotTriedAgainInTheSameSessionOnceItFailed() throws Exception {
        Storage storage = storageWithoutDatabase();

        storage.saveCounts(countsOf(List.of("a")));
        storage.saveCounts(countsOf(List.of("b")));
        storage.isImported("pets.txt");
        storage.load();

        assertEquals(1, connectionAttempts);
    }

    @Test
    public void fileNameIsNotReportedAsImportedWhenTheDatabaseCannotBeAsked() {
        assertFalse(storageWithoutDatabase().isImported("pets.txt"));
    }

    @Test
    public void clearIsRefusedAndKeepsEverythingWhileTheDatabaseIsUnavailable() throws Exception {
        Storage storage = storageWithoutDatabase();
        storage.saveCounts(countsOf(List.of("the", "cat")));

        SQLException refusal = assertThrows(SQLException.class, storage::clear);

        assertTrue(refusal.getMessage().contains("Communications link failure"), refusal.getMessage());
        assertEquals(2, storageWithoutDatabase().load().counts().getWordCount());
    }

    @Test
    public void unreadableSaveDoesNotStopTheRestFromLoading() throws Exception {
        storageWithoutDatabase().saveCounts(countsOf(List.of("the", "cat")));
        Files.write(folder.resolve("cut-short.save"), new byte[] {1, 0});

        Storage.Loaded loaded = storageWithoutDatabase().load();

        assertSameCounts(countsOf(List.of("the", "cat")), loaded.counts());
        assertEquals(1, loaded.setAside());
    }

    @Test
    public void keptSavesAreUploadedOnceTheDatabaseAnswersAgain() throws Exception {
        Storage offline = storageWithoutDatabase();
        offline.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));
        offline.saveCounts(countsOf(List.of("a", "dog")));
        offline.saveGeneratedSentence("The cat.", "WeightedRandomGenerator");
        FakeDatabase database = new FakeDatabase();

        Storage.Loaded loaded = new Storage(database, new PendingSaves(folder)).load();

        assertEquals(3, loaded.uploaded());
        assertSameCounts(countsOf(List.of("the", "cat"), List.of("a", "dog")), loaded.counts());
        assertEquals(List.of("pets.txt"), loaded.files().stream().map(ImportResult::fileName).toList());
        assertEquals(1, database.sentences.size());
        assertTrue(new PendingSaves(folder).all().isEmpty());
    }

    @Test
    public void keptImportWhoseNameTheDatabaseAlreadyHasIsSkippedInsteadOfCountedTwice() throws Exception {
        FakeDatabase database = new FakeDatabase();
        database.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));
        storageWithoutDatabase().saveImport(countsOf(List.of("the", "dog")), importOf("pets.txt", IMPORTED_AT));

        Storage.Loaded loaded = new Storage(database, new PendingSaves(folder)).load();

        assertEquals(List.of("pets.txt"), loaded.skipped());
        assertEquals(0, loaded.uploaded());
        assertSameCounts(countsOf(List.of("the", "cat")), loaded.counts());
        assertTrue(new PendingSaves(folder).all().isEmpty());
    }

    @Test
    public void keptSaveStaysWhenTheDatabaseRefusesItForAnotherReasonThanItsName() throws Exception {
        storageWithoutDatabase().saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));
        FakeDatabase database = new FakeDatabase();
        database.rejections.put("pets.txt", new SQLIntegrityConstraintViolationException("Column cannot be null"));
        Storage storage = new Storage(database, new PendingSaves(folder));

        Storage.Loaded loaded = storage.load();

        assertTrue(loaded.skipped().isEmpty());
        assertEquals(1, new PendingSaves(folder).all().size());
        assertNotNull(storage.databaseProblem());
    }

    @Test
    public void keptSaveTheDatabaseRejectsForItsDataIsSetAsideAndTheRestAreUploaded() throws Exception {
        Storage offline = storageWithoutDatabase();
        offline.saveImport(countsOf(List.of("the", "cat")), importOf("bad.txt", IMPORTED_AT));
        offline.saveImport(countsOf(List.of("a", "dog")), importOf("good.txt", IMPORTED_AT));
        FakeDatabase database = new FakeDatabase();
        database.rejections.put("bad.txt", new SQLDataException("Data too long for column"));
        Storage storage = new Storage(database, new PendingSaves(folder));

        Storage.Loaded loaded = storage.load();

        assertEquals(1, loaded.uploaded());
        assertEquals(1, loaded.setAside());
        assertSameCounts(countsOf(List.of("a", "dog")), loaded.counts());
        assertNull(storage.databaseProblem());
        assertTrue(new PendingSaves(folder).all().isEmpty());
    }

    @Test
    public void uploadIsStillReportedWhenTheDatabaseFailsRightAfterIt() throws Exception {
        storageWithoutDatabase().saveCounts(countsOf(List.of("a", "dog")));
        FakeDatabase database = new FakeDatabase();
        database.failLoading = new SQLException("Communications link failure");
        Storage storage = new Storage(database, new PendingSaves(folder));

        Storage.Loaded loaded = storage.load();

        assertEquals(1, loaded.uploaded());
        assertNotNull(storage.databaseProblem());
    }

    static ImportResult importOf(String fileName, Instant importedAt) {
        return new ImportResult(fileName, "/books/" + fileName, 2, 1, 2, importedAt);
    }

    private Storage storageWithoutDatabase() {
        CorpusRepository unreachable = new CorpusRepository(() -> {
            connectionAttempts++;
            throw new SQLException("Communications link failure");
        });
        return new Storage(unreachable, new PendingSaves(folder));
    }

    /**
     * Stands in for MySQL where a test is about what Storage does with the
     * database's answers: it remembers what was saved, refuses a file name
     * twice like the real table does, and fails on request.
     */
    private static class FakeDatabase extends CorpusRepository {
        final CorpusCounts counts = new CorpusCounts();
        final List<ImportResult> files = new ArrayList<>();
        final List<GeneratedSentence> sentences = new ArrayList<>();
        final Map<String, SQLException> rejections = new HashMap<>();
        SQLException failLoading;

        FakeDatabase() {
            super(() -> {
                throw new SQLException("the fake database needs no connection");
            });
        }

        @Override
        public CorpusCounts loadCounts() throws SQLException {
            if (failLoading != null) {
                throw failLoading;
            }
            CorpusCounts copy = new CorpusCounts();
            copy.merge(counts);
            return copy;
        }

        @Override
        public List<ImportResult> loadFiles() {
            return new ArrayList<>(files);
        }

        @Override
        public boolean isImported(String fileName) {
            return files.stream().anyMatch(file -> file.fileName().equals(fileName));
        }

        @Override
        public CorpusCounts saveImport(CorpusCounts fileCounts, ImportResult result) throws SQLException {
            if (rejections.containsKey(result.fileName())) {
                throw rejections.get(result.fileName());
            }
            if (isImported(result.fileName())) {
                throw new SQLIntegrityConstraintViolationException("Duplicate entry '" + result.fileName() + "'");
            }
            counts.merge(fileCounts);
            files.add(result);
            return fileCounts;
        }

        @Override
        public CorpusCounts saveCounts(CorpusCounts delta) {
            counts.merge(delta);
            return delta;
        }

        @Override
        public void saveGeneratedSentence(GeneratedSentence sentence) {
            sentences.add(sentence);
        }
    }
}
