package com.team23.sentencebuilder.database;

import com.team23.sentencebuilder.io.ImportResult;
import com.team23.sentencebuilder.logic.Boundary;
import com.team23.sentencebuilder.logic.CorpusCounts;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads and writes everything the app keeps in MySQL: the word counts, the
 * list of imported files, and the generated sentences.
 * <p>
 * Counts are always saved as additions on top of what the tables already
 * hold, so saving the counts of one file (or of one typed word) never
 * overwrites what anybody else saved. Every time_stamp column is UTC.
 */
// shortcut: every call opens its own connection, add a pool if per-word auto-complete saves feel slow
public class CorpusRepository {
    private static final int BATCH_SIZE = 5_000;
    private static final List<String> IMPORT_TABLES = List.of("words", "follow", "file");

    private static final String UPSERT_WORD = """
            INSERT INTO words (word, count, occurrence_start_of_sentence, occurrence_end_of_sentence)
            VALUES (?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                count = count + VALUES(count),
                occurrence_start_of_sentence = occurrence_start_of_sentence + VALUES(occurrence_start_of_sentence),
                occurrence_end_of_sentence = occurrence_end_of_sentence + VALUES(occurrence_end_of_sentence)
            """;

    private static final String UPSERT_FOLLOW = """
            INSERT INTO follow (word, following_word, occurrence_of_following_word)
            VALUES (?, ?, ?)
            ON DUPLICATE KEY UPDATE
                occurrence_of_following_word = occurrence_of_following_word + VALUES(occurrence_of_following_word)
            """;

    /** Where connections come from, so tests can swap in a throwaway database. */
    @FunctionalInterface
    interface ConnectionSource {
        Connection open() throws SQLException;
    }

    @FunctionalInterface
    private interface Work {
        void run(Connection conn) throws SQLException;
    }

    /** One row of the words table. */
    record WordCount(String word, int count, int starts, int ends) {
    }

    /** One row of the follow table, or any step from one word (or a sentence start) to the next (or a sentence end). */
    record FollowCount(String word, String next, int seen) {
    }

    private final ConnectionSource connections;

    /**
     * Creates a repository on the database named in the .env file.
     */
    public CorpusRepository() {
        this(DB::getConnection);
    }

    CorpusRepository(ConnectionSource connections) {
        this.connections = connections;
    }

    /**
     * Reads every stored count back into memory.
     *
     * @return - the counts of everything saved so far; empty when nothing was saved
     * @throws SQLException - if the database cannot be reached or read
     */
    public CorpusCounts loadCounts() throws SQLException {
        CorpusCounts counts = new CorpusCounts();
        // one transaction, so both tables are read from the same snapshot even if someone imports meanwhile
        inTransaction(conn -> {
            try (Statement statement = conn.createStatement()) {
                // stream the rows: the follow table of a few novels is too big to buffer whole
                statement.setFetchSize(Integer.MIN_VALUE);
                loadStartsAndEnds(statement, counts);
                loadFollows(statement, counts);
            }
        });
        return counts;
    }

    /**
     * Lists the files that were imported, newest first. The path of a file
     * is not stored, since it only means something on the machine that
     * imported it, so the location of every result is empty.
     *
     * @return - one result per imported file
     * @throws SQLException - if the database cannot be reached or read
     */
    public List<ImportResult> loadFiles() throws SQLException {
        List<ImportResult> files = new ArrayList<>();

        try (Connection conn = connections.open();
             Statement statement = conn.createStatement();
             ResultSet rows = statement.executeQuery("SELECT file_name, total_word_count, sentence_count, "
                     + "new_word_count, time_stamp FROM file ORDER BY time_stamp DESC")) {
            while (rows.next()) {
                files.add(new ImportResult(rows.getString(1), "", rows.getInt(2), rows.getInt(3),
                        rows.getInt(4), utcInstant(rows, 5)));
            }
        }
        return files;
    }

    /**
     * @param fileName - name of a file, without folders
     * @return - true if a file of that name was imported before
     * @throws SQLException - if the database cannot be reached or read
     */
    public boolean isImported(String fileName) throws SQLException {
        try (Connection conn = connections.open();
             PreparedStatement statement = conn.prepareStatement("SELECT 1 FROM file WHERE file_name = ?")) {
            statement.setString(1, fileName);

            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    /**
     * Saves one imported file: its counts and its row in the file table, all
     * or nothing.
     *
     * @param fileCounts - the counts of that file alone
     * @param result - what the file contributed
     * @return - the counts as they were stored, which is what to keep showing
     * @throws SQLException - if a file of that name was already imported, or the database refuses
     */
    public CorpusCounts saveImport(CorpusCounts fileCounts, ImportResult result) throws SQLException {
        CorpusCounts stored = storable(fileCounts);

        inTransaction(conn -> {
            // tables are written in the order clear() empties them, so the two queue up instead of deadlocking
            upsert(conn, stored);

            try (PreparedStatement file = conn.prepareStatement("INSERT INTO file (file_name, total_word_count, "
                    + "sentence_count, new_word_count, time_stamp) VALUES (?, ?, ?, ?, ?)")) {
                file.setString(1, result.fileName());
                file.setInt(2, result.wordCount());
                file.setInt(3, result.sentenceCount());
                file.setInt(4, result.newWords());
                file.setObject(5, utc(result.importedAt()));
                file.executeUpdate();
            }
        });
        return stored;
    }

    /**
     * Adds counts that did not come from a file, such as a word the user
     * picked in auto-complete or a generated sentence that is fed back.
     *
     * @param delta - only the new counts, not the whole session
     * @return - the counts as they were stored, which is what to keep showing
     * @throws SQLException - if the database cannot be reached or refuses
     */
    public CorpusCounts saveCounts(CorpusCounts delta) throws SQLException {
        CorpusCounts stored = storable(delta);

        inTransaction(conn -> upsert(conn, stored));
        return stored;
    }

    /**
     * Deletes every word, follow count, and imported file for everyone who
     * uses the database. Generated sentences are kept.
     *
     * @throws SQLException - if the database cannot be reached or refuses
     */
    public void clear() throws SQLException {
        inTransaction(conn -> {
            try (Statement statement = conn.createStatement()) {
                for (String table : IMPORT_TABLES) {
                    statement.executeUpdate("DELETE FROM " + table);
                }
            }
        });
    }

    /**
     * @param sentence - the sentence, the generator that built it, and when
     * @throws SQLException - if the database cannot be reached or refuses
     */
    public void saveGeneratedSentence(GeneratedSentence sentence) throws SQLException {
        try (Connection conn = connections.open();
             PreparedStatement statement = conn.prepareStatement(
                     "INSERT INTO generated_sentence (sentence, generator, time_stamp) VALUES (?, ?, ?)")) {
            statement.setString(1, sentence.sentence());
            statement.setString(2, sentence.generator());
            statement.setObject(3, utc(sentence.generatedAt()));
            statement.executeUpdate();
        }
    }

    /**
     * @return - every generated sentence that was saved, newest first
     * @throws SQLException - if the database cannot be reached or read
     */
    public List<GeneratedSentence> loadGeneratedSentences() throws SQLException {
        List<GeneratedSentence> sentences = new ArrayList<>();

        try (Connection conn = connections.open();
             Statement statement = conn.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT sentence, generator, time_stamp FROM generated_sentence "
                             + "ORDER BY time_stamp DESC, id DESC")) {
            while (rows.next()) {
                sentences.add(new GeneratedSentence(rows.getString(1), rows.getString(2), utcInstant(rows, 3)));
            }
        }
        return sentences;
    }

    /**
     * Copy of the counts in which a word too long for its column acts as a
     * sentence break, so one junk token cannot fail a whole import.
     */
    // shortcut: such a word is dropped for good, raise SQLTables.MAX_WORD_LENGTH if real words ever hit it
    static CorpusCounts storable(CorpusCounts counts) {
        CorpusCounts storable = new CorpusCounts();

        for (FollowCount step : steps(counts)) {
            addStorable(storable, step.word(), step.next(), step.seen());
        }
        return storable;
    }

    /**
     * @return - every step the counts hold, including the ones from a
     *           sentence start and to a sentence end, which is all it takes
     *           to rebuild them
     */
    static List<FollowCount> steps(CorpusCounts counts) {
        List<FollowCount> steps = new ArrayList<>();

        counts.getStarts().forEach((word, seen) -> steps.add(new FollowCount(Boundary.START, word, seen)));
        counts.getFollows().forEach((word, followers) ->
                followers.forEach((next, seen) -> steps.add(new FollowCount(word, next, seen))));
        counts.getEnds().forEach((word, seen) -> steps.add(new FollowCount(word, Boundary.END, seen)));

        return steps;
    }

    /**
     * Rows are sorted so that two saves running at once lock them in the
     * same order, which keeps MySQL from aborting one as a deadlock.
     *
     * @return - one row for every word the counts mention, including a word
     *           that only ended a sentence or only came before another word,
     *           which a single typed step does without a new occurrence
     */
    static List<WordCount> wordRows(CorpusCounts counts) {
        Map<String, Integer> totals = counts.getTotal();
        Map<String, Integer> starts = counts.getStarts();
        Map<String, Integer> ends = counts.getEnds();

        Set<String> words = new HashSet<>(totals.keySet());
        words.addAll(ends.keySet());
        words.addAll(counts.getFollows().keySet());

        List<WordCount> rows = new ArrayList<>(words.size());

        for (String word : words) {
            rows.add(new WordCount(word, totals.getOrDefault(word, 0),
                    starts.getOrDefault(word, 0), ends.getOrDefault(word, 0)));
        }
        rows.sort(Comparator.comparing(WordCount::word));
        return rows;
    }

    /**
     * @return - one row for every pair of words in a row, sorted for the same reason as the word rows
     */
    static List<FollowCount> followRows(CorpusCounts counts) {
        List<FollowCount> rows = new ArrayList<>();

        counts.getFollows().forEach((word, followers) ->
                followers.forEach((next, seen) -> rows.add(new FollowCount(word, next, seen))));

        rows.sort(Comparator.comparing(FollowCount::word).thenComparing(FollowCount::next));
        return rows;
    }

    private static void addStorable(CorpusCounts storable, String previous, String next, int seen) {
        String from = fits(previous) ? previous : Boundary.START;
        String to = fits(next) ? next : Boundary.END;

        if (!from.equals(Boundary.START) || !to.equals(Boundary.END)) {
            storable.addTransition(from, to, seen);
        }
    }

    private static boolean fits(String word) {
        return word.length() <= SQLTables.MAX_WORD_LENGTH;
    }

    private static void loadStartsAndEnds(Statement statement, CorpusCounts counts) throws SQLException {
        try (ResultSet words = statement.executeQuery(
                "SELECT word, occurrence_start_of_sentence, occurrence_end_of_sentence FROM words")) {
            while (words.next()) {
                addSeen(counts, Boundary.START, words.getString(1), words.getInt(2));
                addSeen(counts, words.getString(1), Boundary.END, words.getInt(3));
            }
        }
    }

    private static void loadFollows(Statement statement, CorpusCounts counts) throws SQLException {
        try (ResultSet follows = statement.executeQuery(
                "SELECT word, following_word, occurrence_of_following_word FROM follow")) {
            while (follows.next()) {
                addSeen(counts, follows.getString(1), follows.getString(2), follows.getInt(3));
            }
        }
    }

    private static void addSeen(CorpusCounts counts, String previous, String next, int seen) {
        if (seen > 0) {
            counts.addTransition(previous, next, seen);
        }
    }

    private static void upsert(Connection conn, CorpusCounts counts) throws SQLException {
        try (PreparedStatement word = conn.prepareStatement(UPSERT_WORD)) {
            int batched = 0;

            for (WordCount row : wordRows(counts)) {
                word.setString(1, row.word());
                word.setInt(2, row.count());
                word.setInt(3, row.starts());
                word.setInt(4, row.ends());
                word.addBatch();

                if (++batched % BATCH_SIZE == 0) {
                    word.executeBatch();
                }
            }
            word.executeBatch();
        }

        try (PreparedStatement follow = conn.prepareStatement(UPSERT_FOLLOW)) {
            int batched = 0;

            for (FollowCount row : followRows(counts)) {
                follow.setString(1, row.word());
                follow.setString(2, row.next());
                follow.setInt(3, row.seen());
                follow.addBatch();

                if (++batched % BATCH_SIZE == 0) {
                    follow.executeBatch();
                }
            }
            follow.executeBatch();
        }
    }

    private void inTransaction(Work work) throws SQLException {
        try (Connection conn = connections.open()) {
            // nothing is kept unless the work finishes: closing a connection mid-transaction rolls it back
            conn.setAutoCommit(false);
            work.run(conn);
            conn.commit();
        }
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant utcInstant(ResultSet rows, int column) throws SQLException {
        return rows.getObject(column, LocalDateTime.class).toInstant(ZoneOffset.UTC);
    }
}
