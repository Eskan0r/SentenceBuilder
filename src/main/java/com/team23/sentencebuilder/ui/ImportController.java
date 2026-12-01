package com.team23.sentencebuilder.ui;

import com.team23.sentencebuilder.database.Storage;
import com.team23.sentencebuilder.io.ImportResult;
import com.team23.sentencebuilder.io.TextImporter;
import com.team23.sentencebuilder.logic.CorpusCounts;
import com.team23.sentencebuilder.logic.ImportException;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Controller of the Import tab. It lets the user pick a text file, imports it on a background thread
 * with a progress bar, and then shows what the session now holds: the files
 * that were imported and every word with its counts.
 * <p>
 * Everything shown here is also saved through a {@link Storage}: in the
 * team's MySQL database, or on this computer while the database cannot be
 * reached. It is loaded when the window opens, an import is saved before it
 * shows up, and clearing deletes it in the database too. The
 * {@link CorpusCounts} held here mirrors what was loaded and saved, and the
 * other tabs generate from it through {@link MainController}.
 *
 * @author Ronak Chavva
 */
public class ImportController {
    private static final DateTimeFormatter IMPORTED_AT_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    @FXML
    private Button importButton;

    @FXML
    private Button cancelButton;

    @FXML
    private Button clearButton;

    @FXML
    private ProgressBar progressBar;

    @FXML
    private Label statusLabel;

    @FXML
    private Label wordsLabel;

    @FXML
    private TableView<ImportResult> filesTable;

    @FXML
    private TableColumn<ImportResult, String> fileNameColumn;

    @FXML
    private TableColumn<ImportResult, Integer> fileWordsColumn;

    @FXML
    private TableColumn<ImportResult, Integer> fileSentencesColumn;

    @FXML
    private TableColumn<ImportResult, Integer> fileNewWordsColumn;

    @FXML
    private TableColumn<ImportResult, String> importedAtColumn;

    @FXML
    private TableView<WordRow> wordsTable;

    @FXML
    private TableColumn<WordRow, String> wordColumn;

    @FXML
    private TableColumn<WordRow, Integer> countColumn;

    @FXML
    private TableColumn<WordRow, Integer> startsColumn;

    @FXML
    private TableColumn<WordRow, Integer> endsColumn;

    @FXML
    private TextField filterField;

    private final TextImporter importer = new TextImporter();
    private final Storage storage = new Storage();
    private final ObservableList<ImportResult> importedFiles = FXCollections.observableArrayList();
    private final ObservableList<WordRow> allWords = FXCollections.observableArrayList();
    private final FilteredList<WordRow> filteredWords = new FilteredList<>(allWords);
    private final SortedList<WordRow> sortedWords = new SortedList<>(filteredWords);
    private final BooleanProperty importing = new SimpleBooleanProperty(false);

    // false until the saved data is loaded and while a save or a clear is running: importing on top
    // of counts that do not match the database would show, and count as new, the wrong words
    private final BooleanProperty ready = new SimpleBooleanProperty(false);

    private CorpusCounts counts = new CorpusCounts();
    private Task<ImportResult> importTask;
    private ReadOnlyBooleanProperty selected;
    private boolean wordsNeedRefresh;

    /**
     * @return - the storage every tab saves through, so the window shares one view of whether the database answers
     */
    Storage storage() {
        return storage;
    }

    /**
     * @return - the counts shown here; read them on the JavaFX thread, which is where they change
     */
    CorpusCounts counts() {
        return counts;
    }

    ReadOnlyBooleanProperty readyProperty() {
        return ready;
    }

    void connect(ReadOnlyBooleanProperty selected, ReadOnlyBooleanProperty unsavedWords) {
        this.selected = selected;
        clearButton.disableProperty().bind(
                Bindings.isEmpty(importedFiles).or(importing).or(ready.not()).or(unsavedWords));
        selected.addListener((observable, wasSelected, isSelected) -> {
            if (isSelected && wordsNeedRefresh) {
                refreshWordTable();
            }
        });
    }

    void mergeLearnedCounts(CorpusCounts learned) {
        counts.merge(learned);
        wordsNeedRefresh = true;
        if (selected.get()) {
            refreshWordTable();
        }
    }

    @FXML
    private void initialize() {
        importButton.disableProperty().bind(importing.or(ready.not()));
        cancelButton.disableProperty().bind(importing.not());

        wireFilesTable();
        wireWordsTable();
        loadSavedData();
    }

    /**
     * Shows a file chooser and imports whatever text file the user picks.
     */
    @FXML
    private void onImportClicked() {
        if (importing.get()) {
            return;
        }

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Import Text File");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Text files (*.txt, *.text)", "*.txt", "*.text"),
                new FileChooser.ExtensionFilter("All files (*.*)", "*.*"));

        File chosen = chooser.showOpenDialog(window());

        if (chosen != null) {
            startImport(chosen.toPath());
        }
    }

    /**
     * Stops the file that is being read, if there is one. Words already
     * counted before the cancel are thrown away with the rest of the file.
     * A file that is already being saved can no longer be cancelled.
     */
    @FXML
    private void onCancelClicked() {
        if (importTask != null) {
            importTask.cancel(true);
        }
    }

    /**
     * Deletes everything that was imported, here and in the database, after
     * confirming with the user.
     */
    @FXML
    private void onClearClicked() {
        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION);
        confirmation.initOwner(window());
        confirmation.setTitle("Clear All Data");
        confirmation.setHeaderText("Clear all imported text?");
        confirmation.setContentText("Every imported file, word count, and transition will be deleted from the "
                + "database, for everyone on the team and not only in this window. This cannot be undone.");

        if (confirmation.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }

        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws SQLException {
                storage.clear();
                return null;
            }
        };

        task.setOnSucceeded(event -> {
            counts = new CorpusCounts();
            importedFiles.clear();
            allWords.clear();
            wordsNeedRefresh = false;
            wordsLabel.setText("No words yet");
            progressBar.setProgress(0.0);
            statusLabel.setText("Everything was cleared. Choose a text file to begin.");
            ready.set(true);
        });

        task.setOnFailed(event -> {
            ready.set(true);
            statusLabel.setText("Could not clear the database: " + describe(task.getException()));
        });

        ready.set(false);
        statusLabel.setText("Clearing the database...");
        runInBackground(task, "database-clear");
    }

    /**
     * Fills the tab with what earlier sessions saved. Runs off the JavaFX
     * thread because the database is on the network.
     */
    private void loadSavedData() {
        Task<Storage.Loaded> task = new Task<>() {
            @Override
            protected Storage.Loaded call() throws IOException {
                return storage.load();
            }
        };

        task.setOnSucceeded(event -> {
            Storage.Loaded loaded = task.getValue();
            counts = loaded.counts();
            importedFiles.setAll(loaded.files());

            if (counts.getWordCount() > 0) {
                refreshWordTable();
            }
            statusLabel.setText(loadStatus(loaded));
            ready.set(true);
        });

        task.setOnFailed(event -> statusLabel.setText("Could not load saved data ("
                + describe(task.getException()) + ")."));

        statusLabel.setText("Loading saved data from the database...");
        runInBackground(task, "database-load");
    }

    /**
     * @return - the status line for a finished startup load: where the data
     *           came from and what happened to saves kept on this computer
     */
    private String loadStatus(Storage.Loaded loaded) {
        StringBuilder status = new StringBuilder(storage.databaseProblem() == null
                ? String.format("Imported files loaded from the database: %,d.", loaded.files().size())
                : String.format("Database unavailable (%s). Imported files kept on this computer: %,d.",
                        describe(storage.databaseProblem()), loaded.files().size()));

        if (loaded.uploaded() > 0) {
            status.append(String.format(" Saves uploaded from this computer: %,d.", loaded.uploaded()));
        }
        if (!loaded.skipped().isEmpty()) {
            status.append(" Skipped, already in the database: ")
                    .append(String.join(", ", loaded.skipped())).append('.');
        }
        if (loaded.setAside() > 0) {
            status.append(String.format(" Unusable saves set aside as .bad files in local-data: %,d.",
                    loaded.setAside()));
        }
        return status.toString();
    }

    /**
     * Saves a file that was read and, once it is stored, shows it.
     * This half of an import cannot be cancelled: it starts on the JavaFX
     * thread after the read has finished, so a cancel click can never land
     * between the file being kept and the window dropping it.
     *
     * @param fileCounts - the counts of that file alone
     * @param read - what the importer reported for the file
     */
    private void saveImport(CorpusCounts fileCounts, ImportResult read) {
        // the importer counted into empty counts, so it reported every word of the file as new
        Set<String> knownWords = counts.getTotal().keySet();
        int newWords = (int) fileCounts.getTotal().keySet().stream()
                .filter(word -> !knownWords.contains(word))
                .count();
        ImportResult result = new ImportResult(read.fileName(), read.location(), read.wordCount(),
                read.sentenceCount(), newWords, read.importedAt());

        Task<CorpusCounts> task = new Task<>() {
            @Override
            protected CorpusCounts call() throws SQLException, IOException {
                return storage.saveImport(fileCounts, result);
            }
        };

        task.setOnSucceeded(event -> {
            counts.merge(task.getValue());
            importedFiles.add(0, result);
            refreshWordTable();
            progressBar.setProgress(1.0);
            statusLabel.setText(String.format("Imported %s - %,d words in %,d sentences, %,d of them new to this session.%s",
                    result.fileName(), result.wordCount(), result.sentenceCount(), result.newWords(),
                    storage.databaseProblem() == null
                            ? ""
                            : " Kept on this computer until the database can be reached."));
            ready.set(true);
        });

        task.setOnFailed(event -> {
            ready.set(true);
            progressBar.setProgress(0.0);
            statusLabel.setText("Import failed: " + describe(task.getException()));
        });

        ready.set(false);
        progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        statusLabel.setText("Saving " + result.fileName() + "...");
        runInBackground(task, "database-save");
    }

    /**
     * Reads the file off the JavaFX thread so the window stays responsive
     * while a large novel is being read. The file is counted on its own, so
     * a cancelled or failed read leaves nothing behind, and only a read that
     * finished is handed on to be saved.
     *
     * @param path - file to import
     */
    private void startImport(Path path) {
        String fileName = path.getFileName().toString();
        CorpusCounts fileCounts = new CorpusCounts();

        // covers what the database cannot be asked about: files kept on this computer, and any file while it is down
        if (importedFiles.stream().anyMatch(file -> file.fileName().equalsIgnoreCase(fileName))) {
            statusLabel.setText("Import failed: " + fileName + " was already imported.");
            return;
        }

        Task<ImportResult> task = new Task<>() {
            @Override
            protected ImportResult call() throws Exception {
                // asks the database too, for files a teammate imported since this window opened
                if (storage.isImported(fileName)) {
                    throw new ImportException(fileName + " was already imported.");
                }

                return importer.importFile(path, fileCounts,
                        (fraction, message) -> {
                            updateProgress(fraction, 1.0);
                            updateMessage(message);
                        },
                        this::isCancelled);
            }
        };

        task.setOnSucceeded(event -> {
            finishImportDisplay();
            saveImport(fileCounts, task.getValue());
        });

        task.setOnCancelled(event -> {
            finishImportDisplay();
            progressBar.setProgress(0.0);
            statusLabel.setText("Import cancelled. Nothing from that file was kept.");
        });

        task.setOnFailed(event -> {
            finishImportDisplay();
            progressBar.setProgress(0.0);
            statusLabel.setText("Import failed: " + describe(task.getException()));
        });

        importTask = task;
        progressBar.progressProperty().bind(task.progressProperty());
        statusLabel.textProperty().unbind();
        statusLabel.textProperty().bind(task.messageProperty());
        importing.set(true);

        runInBackground(task, "text-import");
    }

    /**
     * Puts the status label and the progress bar back under the control of
     * this controller once a task is no longer running.
     */
    private void finishImportDisplay() {
        statusLabel.textProperty().unbind();
        progressBar.progressProperty().unbind();
        importing.set(false);
        importTask = null;
    }

    static void runInBackground(Task<?> task, String threadName) {
        Thread worker = new Thread(task, threadName);
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * @return - a one line reason for the status label; database drivers put
     *           several lines in a message and the first says what went wrong
     */
    static String describe(Throwable cause) {
        String message = cause == null ? null : cause.getMessage();

        if (message == null || message.isBlank()) {
            return cause == null ? "unknown error" : cause.getClass().getSimpleName();
        }
        String firstLine = message.strip().lines().findFirst().orElse(message);

        // the message of a file system error is only a path, which says nothing without the kind of error
        return cause instanceof FileSystemException
                ? cause.getClass().getSimpleName() + ": " + firstLine
                : firstLine;
    }

    /**
     * Rebuilds the word table from the session counts and refreshes the
     * summary label. Must run on the JavaFX thread after an import finished.
     */
    private void refreshWordTable() {
        Map<String, Integer> totals = counts.getTotal();
        Map<String, Integer> starts = counts.getStarts();
        Map<String, Integer> ends = counts.getEnds();

        List<WordRow> rows = new ArrayList<>(totals.size());

        for (Map.Entry<String, Integer> wordEntry : totals.entrySet()) {
            String word = wordEntry.getKey();
            rows.add(new WordRow(word, wordEntry.getValue(),
                    starts.getOrDefault(word, 0), ends.getOrDefault(word, 0)));
        }

        allWords.setAll(rows);
        wordsNeedRefresh = false;
        wordsLabel.setText(String.format("%,d unique words in this session", rows.size()));
    }

    /**
     * Sets up the imported files table: newest import on top, five columns,
     * and a hint when there is nothing to show.
     */
    private void wireFilesTable() {
        filesTable.setItems(importedFiles);
        filesTable.setPlaceholder(new Label("No files imported yet."));

        fileNameColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().fileName()));
        fileWordsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().wordCount()));
        fileSentencesColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().sentenceCount()));
        fileNewWordsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().newWords()));
        importedAtColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(IMPORTED_AT_FORMAT.format(cell.getValue().importedAt())));
    }

    /**
     * Sets up the word table: sorted alphabetically unless the user clicks
     * another column, filterable through the filter field, and with a hint
     * when no words have been imported yet.
     */
    private void wireWordsTable() {
        wordsTable.setItems(sortedWords);
        wordsTable.setPlaceholder(new Label("No words yet. Import a text file to fill this table."));

        wordColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().word()));
        countColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().count()));
        startsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().starts()));
        endsColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().ends()));

        sortedWords.comparatorProperty().bind(wordsTable.comparatorProperty());
        wordColumn.setSortType(TableColumn.SortType.ASCENDING);
        wordsTable.getSortOrder().add(wordColumn);

        filterField.textProperty().addListener((observable, oldText, newText) -> {
            String query = newText == null ? "" : newText.trim().toLowerCase(Locale.ROOT);
            filteredWords.setPredicate(query.isEmpty()
                    ? null
                    : row -> row.word().toLowerCase(Locale.ROOT).contains(query));
        });
    }

    /**
     * @return - the window that dialogs should hang off of
     */
    private Window window() {
        return statusLabel.getScene() == null ? null : statusLabel.getScene().getWindow();
    }
}
