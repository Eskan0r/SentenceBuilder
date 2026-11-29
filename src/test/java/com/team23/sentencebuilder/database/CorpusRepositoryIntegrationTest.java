package com.team23.sentencebuilder.database;

import com.team23.sentencebuilder.io.ImportResult;
import com.team23.sentencebuilder.logic.Boundary;
import com.team23.sentencebuilder.logic.CorpusCounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

import static com.team23.sentencebuilder.database.CorpusRepositoryTest.assertSameCounts;
import static com.team23.sentencebuilder.database.CorpusRepositoryTest.countsOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the repository's SQL against a real MySQL server. Skipped unless a
 * throwaway database is named on the command line:
 * <pre>
 * ./mvnw test -Dtest.db.url="jdbc:mysql://127.0.0.1:3306/sentencebuilder_test?rewriteBatchedStatements=true" \
 *     -Dtest.db.user=root -Dtest.db.password=
 * </pre>
 * Never point it at the shared RDS database: every test drops and recreates
 * the tables. As a guard, it only runs when the database name ends in _test.
 */
@EnabledIfSystemProperty(named = "test.db.url", matches = ".+/\\w+_test(\\?.*)?",
        disabledReason = "needs -Dtest.db.url naming a throwaway database whose name ends in _test")
public class CorpusRepositoryIntegrationTest {
    private static final Instant IMPORTED_AT = Instant.parse("2026-11-28T20:15:30Z");

    // the tables as DB.main first created them on RDS, before columns were renamed and added
    private static final List<String> FIRST_VERSION_TABLES = List.of(
            "CREATE TABLE words (word VARCHAR(100) NOT NULL, count INT NOT NULL DEFAULT 0, "
                    + "occurence_start_of_sentence INT NOT NULL DEFAULT 0, "
                    + "occurence_end_of_sentence INT NOT NULL DEFAULT 0, PRIMARY KEY (word))",
            "CREATE TABLE follow (word VARCHAR(100) NOT NULL, following_word VARCHAR(100) NOT NULL, "
                    + "occurence_of_following_word INT NOT NULL DEFAULT 0, PRIMARY KEY (word, following_word))",
            "CREATE TABLE file (file_name VARCHAR(255) NOT NULL, total_word_count INT NOT NULL DEFAULT 0, "
                    + "time_stamp DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (file_name))");

    private final CorpusRepository repository = new CorpusRepository(CorpusRepositoryIntegrationTest::open);

    @BeforeEach
    public void recreateTables() throws SQLException {
        dropAndCreateTables();
    }

    @Test
    public void savedImportLoadsBackWithTheSameCounts() throws SQLException {
        CorpusCounts imported = countsOf(List.of("the", "cat", "sat"), List.of("the", "dog", "sat"));

        repository.saveImport(imported, importOf("pets.txt", IMPORTED_AT));

        assertSameCounts(imported, repository.loadCounts());
    }

    @Test
    public void savedImportIsListedWithItsNumbers() throws SQLException {
        ImportResult saved = new ImportResult("pets.txt", "/books/pets.txt", 6, 2, 4, IMPORTED_AT);

        repository.saveImport(countsOf(List.of("the", "cat")), saved);

        ImportResult listed = repository.loadFiles().getFirst();
        assertEquals("pets.txt", listed.fileName());
        assertEquals(6, listed.wordCount());
        assertEquals(2, listed.sentenceCount());
        assertEquals(4, listed.newWords());
        assertEquals(IMPORTED_AT, listed.importedAt());
    }

    @Test
    public void filesAreListedNewestFirst() throws SQLException {
        repository.saveImport(countsOf(List.of("a")), importOf("older.txt", IMPORTED_AT));
        repository.saveImport(countsOf(List.of("b")), importOf("newer.txt", IMPORTED_AT.plusSeconds(60)));

        List<String> names = repository.loadFiles().stream().map(ImportResult::fileName).toList();

        assertEquals(List.of("newer.txt", "older.txt"), names);
    }

    @Test
    public void laterImportAddsToTheCountsAlreadySaved() throws SQLException {
        repository.saveImport(countsOf(List.of("the", "cat")), importOf("first.txt", IMPORTED_AT));

        repository.saveImport(countsOf(List.of("the", "dog"), List.of("cat")),
                importOf("second.txt", IMPORTED_AT));

        CorpusCounts both = countsOf(List.of("the", "cat"), List.of("the", "dog"), List.of("cat"));
        assertSameCounts(both, repository.loadCounts());
    }

    @Test
    public void wordsThatDifferOnlyByAccentStaySeparate() throws SQLException {
        repository.saveCounts(countsOf(List.of("fiance"), List.of("fiancé"), List.of("fiancé")));

        CorpusCounts loaded = repository.loadCounts();

        assertEquals(1, loaded.getTotal().get("fiance"));
        assertEquals(2, loaded.getTotal().get("fiancé"));
    }

    @Test
    public void wordLongerThanTheColumnDoesNotFailTheSave() throws SQLException {
        String tooLong = "a".repeat(SQLTables.MAX_WORD_LENGTH + 1);

        repository.saveCounts(countsOf(List.of("the", tooLong, "cat")));

        assertSameCounts(countsOf(List.of("the"), List.of("cat")), repository.loadCounts());
    }

    @Test
    public void savingReturnsTheCountsAsTheyWereStored() throws SQLException {
        String tooLong = "a".repeat(SQLTables.MAX_WORD_LENGTH + 1);

        CorpusCounts storedImport = repository.saveImport(
                countsOf(List.of("the", tooLong, "cat")), importOf("junk.txt", IMPORTED_AT));
        CorpusCounts storedDelta = repository.saveCounts(countsOf(List.of("a", tooLong)));

        assertSameCounts(countsOf(List.of("the"), List.of("cat")), storedImport);
        assertSameCounts(countsOf(List.of("a")), storedDelta);
    }

    @Test
    public void sentenceEndSavedOnItsOwnRaisesTheEndCount() throws SQLException {
        CorpusCounts typedWords = new CorpusCounts();
        typedWords.addTransition(Boundary.START, "the");
        typedWords.addTransition("the", "cat");
        repository.saveCounts(typedWords);
        CorpusCounts sentenceEnd = new CorpusCounts();
        sentenceEnd.addTransition("cat", Boundary.END);

        repository.saveCounts(sentenceEnd);

        assertSameCounts(countsOf(List.of("the", "cat")), repository.loadCounts());
    }

    @Test
    public void fileNameCanOnlyBeImportedOnce() throws SQLException {
        repository.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));

        assertThrows(SQLException.class, () -> repository.saveImport(
                countsOf(List.of("the", "dog")), importOf("pets.txt", IMPORTED_AT)));

        assertTrue(repository.isImported("pets.txt"));
        assertFalse(repository.isImported("other.txt"));
    }

    @Test
    public void importThatFailsPartWayLeavesNoCountsBehind() throws SQLException {
        CorpusCounts first = countsOf(List.of("the", "cat"));
        repository.saveImport(first, importOf("pets.txt", IMPORTED_AT));

        // the counts are written before the file row, which is what gets refused here
        assertThrows(SQLException.class, () -> repository.saveImport(
                countsOf(List.of("the", "dog")), importOf("pets.txt", IMPORTED_AT)));

        assertSameCounts(first, repository.loadCounts());
    }

    @Test
    public void clearDeletesCountsAndFilesButKeepsSentenceHistory() throws SQLException {
        repository.saveImport(countsOf(List.of("the", "cat")), importOf("pets.txt", IMPORTED_AT));
        repository.saveGeneratedSentence(new GeneratedSentence("The cat.", "WeightedRandomGenerator", IMPORTED_AT));

        repository.clear();

        assertEquals(0, repository.loadCounts().getWordCount());
        assertTrue(repository.loadCounts().getFollows().isEmpty());
        assertTrue(repository.loadFiles().isEmpty());
        assertEquals(1, repository.loadGeneratedSentences().size());
    }

    @Test
    public void generatedSentencesComeBackNewestFirst() throws SQLException {
        GeneratedSentence older = new GeneratedSentence("The cat sat.", "WeightedRandomGenerator", IMPORTED_AT);
        GeneratedSentence newer = new GeneratedSentence("The dog ran.", "BeamSearchGenerator", IMPORTED_AT);
        repository.saveGeneratedSentence(older);
        repository.saveGeneratedSentence(newer);

        List<GeneratedSentence> history = repository.loadGeneratedSentences();

        assertEquals(List.of(newer, older), history);
    }

    @Test
    public void sentenceSavedLateIsListedByTheTimeItWasGenerated() throws SQLException {
        GeneratedSentence newer =
                new GeneratedSentence("The dog ran.", "BeamSearchGenerator", IMPORTED_AT.plusSeconds(60));
        GeneratedSentence older = new GeneratedSentence("The cat sat.", "WeightedRandomGenerator", IMPORTED_AT);
        repository.saveGeneratedSentence(newer);

        // as when it was kept on a computer during an outage and uploaded afterwards
        repository.saveGeneratedSentence(older);

        assertEquals(List.of(newer, older), repository.loadGeneratedSentences());
    }

    @Test
    public void emptyFirstVersionTablesAreReplaced() throws SQLException {
        CorpusCounts counts = countsOf(List.of("the", "cat"));
        try (Connection conn = open()) {
            createFirstVersionTables(conn);

            DB.createTables(conn);
        }

        repository.saveImport(counts, importOf("pets.txt", IMPORTED_AT));
        assertSameCounts(counts, repository.loadCounts());
    }

    @Test
    public void firstVersionTablesHoldingDataAreLeftAlone() throws SQLException {
        try (Connection conn = open(); Statement statement = conn.createStatement()) {
            createFirstVersionTables(conn);
            statement.execute("INSERT INTO follow (word, following_word, occurence_of_following_word) "
                    + "VALUES ('the', 'cat', 1)");

            assertThrows(SQLException.class, () -> DB.createTables(conn));

            try (ResultSet rows = statement.executeQuery("SELECT occurence_of_following_word FROM follow")) {
                assertTrue(rows.next(), "the row that was there is gone");
            }
        }
    }

    private static void createFirstVersionTables(Connection conn) throws SQLException {
        try (Statement statement = conn.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS words, follow, file, generated_sentence");
            for (String table : FIRST_VERSION_TABLES) {
                statement.execute(table);
            }
        }
    }

    private static ImportResult importOf(String fileName, Instant importedAt) {
        return new ImportResult(fileName, "/books/" + fileName, 0, 0, 0, importedAt);
    }

    static void dropAndCreateTables() throws SQLException {
        try (Connection conn = open(); Statement statement = conn.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS words, follow, file, generated_sentence");
            DB.createTables(conn);
        }
    }

    static Connection open() throws SQLException {
        return DriverManager.getConnection(System.getProperty("test.db.url"),
                System.getProperty("test.db.user", "root"), System.getProperty("test.db.password", ""));
    }
}
