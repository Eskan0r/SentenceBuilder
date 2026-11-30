package com.team23.sentencebuilder.database;

import com.team23.sentencebuilder.database.PendingSaves.Pending;
import com.team23.sentencebuilder.io.ImportResult;
import com.team23.sentencebuilder.logic.CorpusCounts;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Where the app saves things: the team's database while it answers, and a
 * folder on this computer when it does not.
 * <p>
 * The first failure, whatever its reason, moves the rest of the session to
 * this computer, because every further attempt would wait for the connection
 * to time out again. What is kept here is uploaded by {@link #load()} the
 * next time the app starts with the database answering.
 * <p>
 * While the database is unavailable only what is kept here can be read back,
 * not what the database holds.
 */
public class Storage {
    // next to .env on purpose: what is kept here belongs to the database that .env names
    private static final Path FOLDER = Path.of("local-data");

    /**
     * What a session starts from.
     *
     * @param counts - every count that could be read
     * @param files - the imported files, newest first
     * @param uploaded - how many saves kept on this computer were sent to the database just now
     * @param skipped - names of kept imports that were dropped because the database already has a file of that name
     * @param setAside - how many files in the folder on this computer could not be read, or were
     *                   turned down by the database for their data, and now sit there as .bad files
     */
    public record Loaded(CorpusCounts counts, List<ImportResult> files, int uploaded, List<String> skipped,
                         int setAside) {
    }

    @FunctionalInterface
    private interface Question<T> {
        T ask() throws SQLException, IOException;
    }

    /**
     * How far an upload got, which is worth reporting even if the database
     * fails right after it.
     */
    private static final class Upload {
        private int sent;
        private final List<String> skipped = new ArrayList<>();
    }

    private final CorpusRepository database;
    private final PendingSaves kept;

    // background tasks set this, and the JavaFX thread reads it to word its messages
    private volatile SQLException databaseProblem;

    /**
     * Creates the storage of the database named in the .env file, falling
     * back to the local-data folder next to it.
     */
    public Storage() {
        this(new CorpusRepository(), new PendingSaves(FOLDER));
    }

    Storage(CorpusRepository database, PendingSaves kept) {
        this.database = database;
        this.kept = kept;
    }

    /**
     * @return - why the database is not being used this session, or null while it answers
     */
    public SQLException databaseProblem() {
        return databaseProblem;
    }

    /**
     * Reads what a session starts from. If the database answers, the saves
     * kept on this computer are uploaded to it first.
     *
     * @return - the database's contents, or what is kept on this computer if it is unavailable
     * @throws IOException - if the folder on this computer cannot be read
     */
    public Loaded load() throws IOException {
        Upload upload = new Upload();

        Optional<Loaded> fromDatabase = ask(() -> {
            upload(upload);

            return new Loaded(database.loadCounts(), database.loadFiles(), upload.sent, upload.skipped,
                    kept.countSetAside());
        });

        if (fromDatabase.isPresent()) {
            return fromDatabase.get();
        }

        CorpusCounts counts = new CorpusCounts();
        List<ImportResult> files = new ArrayList<>();

        for (Pending save : kept.all()) {
            counts.merge(save.counts());

            if (save.file() != null) {
                files.add(save.file());
            }
        }
        files.sort(Comparator.comparing(ImportResult::importedAt).reversed());

        return new Loaded(counts, files, upload.sent, upload.skipped, kept.countSetAside());
    }

    /**
     * @param fileName - name of a file, without folders
     * @return - true if the database has a file of that name; false if it does not or cannot be asked
     */
    // shortcut: files kept on this computer are not looked at; the Import tab checks its own list, and a repeat is skipped at upload
    public boolean isImported(String fileName) {
        if (databaseProblem != null) {
            return false;
        }
        try {
            return database.isImported(fileName);
        } catch (SQLException problem) {
            databaseProblem = problem;
            return false;
        }
    }

    /**
     * Saves one imported file, in the database or else on this computer.
     *
     * @param fileCounts - the counts of that file alone
     * @param result - what the file contributed
     * @return - the counts as they were stored, which is what to keep showing
     * @throws SQLException - if the database answered and already has a file of that name
     * @throws IOException - if the database is unavailable and the folder on this computer cannot be written
     */
    public CorpusCounts saveImport(CorpusCounts fileCounts, ImportResult result) throws SQLException, IOException {
        CorpusCounts stored = CorpusRepository.storable(fileCounts);

        if (databaseProblem == null) {
            try {
                return database.saveImport(stored, result);
            } catch (SQLIntegrityConstraintViolationException refused) {
                // the database answered and said no, the file name is taken: a refusal, not an outage to work around
                throw refused;
            } catch (SQLException problem) {
                databaseProblem = problem;
            }
        }
        kept.add(result, stored, null);
        return stored;
    }

    /**
     * Adds counts that did not come from a file, in the database or else on
     * this computer.
     *
     * @param delta - only the new counts, not the whole session
     * @return - the counts as they were stored, which is what to keep showing
     * @throws IOException - if the database is unavailable and the folder on this computer cannot be written
     */
    public CorpusCounts saveCounts(CorpusCounts delta) throws IOException {
        CorpusCounts stored = CorpusRepository.storable(delta);

        if (ask(() -> database.saveCounts(stored)).isEmpty()) {
            kept.add(null, stored, null);
        }
        return stored;
    }

    /**
     * @param sentence - the sentence as it was shown to the user
     * @param generator - name of the generator that built it
     * @throws IOException - if the database is unavailable and the folder on this computer cannot be written
     */
    public void saveGeneratedSentence(String sentence, String generator) throws IOException {
        GeneratedSentence generated = new GeneratedSentence(sentence, generator, Instant.now());

        Optional<GeneratedSentence> inDatabase = ask(() -> {
            database.saveGeneratedSentence(generated);
            return generated;
        });

        if (inDatabase.isEmpty()) {
            kept.add(null, new CorpusCounts(), generated);
        }
    }

    /**
     * @return - the generated sentences, newest first: the database's, or
     *           the ones kept on this computer if it is unavailable
     * @throws IOException - if the folder on this computer cannot be read
     */
    public List<GeneratedSentence> loadGeneratedSentences() throws IOException {
        Optional<List<GeneratedSentence>> fromDatabase = ask(database::loadGeneratedSentences);

        if (fromDatabase.isPresent()) {
            return fromDatabase.get();
        }

        List<GeneratedSentence> sentences = new ArrayList<>();

        for (Pending save : kept.all()) {
            if (save.sentence() != null) {
                sentences.add(save.sentence());
            }
        }
        sentences.sort(Comparator.comparing(GeneratedSentence::generatedAt).reversed());

        return sentences;
    }

    /**
     * Deletes every word, follow count, and imported file in the database.
     * Needs the database: nothing is deleted anywhere while it is unavailable.
     *
     * @throws SQLException - if the database is unavailable or refuses
     */
    public void clear() throws SQLException {
        if (databaseProblem == null) {
            try {
                database.clear();
                return;
            } catch (SQLException problem) {
                databaseProblem = problem;
            }
        }
        throw new SQLException("nothing was deleted, the database is unavailable: "
                + databaseProblem.getMessage(), databaseProblem);
    }

    /**
     * Sends every save kept on this computer to the database and forgets it
     * here once the database has it.
     *
     * @param upload - receives how many saves were sent and which imports were skipped
     */
    // shortcut: a crash between the database taking a save and its file being removed sends it again on the
    // next start. An import is then skipped by its name, but counts on their own and a generated sentence are
    // stored twice; give every save an id recorded in the same transaction if that ever matters.
    private void upload(Upload upload) throws SQLException, IOException {
        for (Pending save : kept.all()) {
            try {
                send(save);
                upload.sent++;
            } catch (SQLIntegrityConstraintViolationException refused) {
                if (save.file() == null || !database.isImported(save.file().fileName())) {
                    // not the one refusal that is understood, so the save stays and this counts as a failure
                    throw refused;
                }
                // a file of that name is in the database: this one got there after all, or a teammate
                // imported it meanwhile. Sending these counts as well would count the file twice.
                upload.skipped.add(save.file().fileName());
            } catch (SQLDataException turnedDown) {
                // the database will never take this one as it is, and waiting behind it would block every later save
                kept.setAside(save);
                continue;
            }
            kept.remove(save);
        }
    }

    private void send(Pending save) throws SQLException {
        if (save.file() != null) {
            database.saveImport(save.counts(), save.file());
        } else if (save.sentence() != null) {
            database.saveGeneratedSentence(save.sentence());
        } else {
            database.saveCounts(save.counts());
        }
    }

    /**
     * Asks the database, unless it already failed this session.
     *
     * @return - the answer, or empty if the database is, or just became, unavailable
     */
    private <T> Optional<T> ask(Question<T> question) throws IOException {
        if (databaseProblem != null) {
            return Optional.empty();
        }
        try {
            return Optional.of(question.ask());
        } catch (SQLException problem) {
            databaseProblem = problem;
            return Optional.empty();
        }
    }
}
