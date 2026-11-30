package com.team23.sentencebuilder.ui;

import com.team23.sentencebuilder.database.GeneratedSentence;
import com.team23.sentencebuilder.database.Storage;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;

import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Controller of the Sentence History tab: every generated sentence saved
 * through {@link Storage}, newest first, reloaded each time the tab is opened
 * so sentences teammates generated show up too.
 */
public class HistoryController {
    private static final DateTimeFormatter GENERATED_AT_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    @FXML
    private Label statusLabel;

    @FXML
    private TableView<GeneratedSentence> sentencesTable;

    @FXML
    private TableColumn<GeneratedSentence, String> sentenceColumn;

    @FXML
    private TableColumn<GeneratedSentence, String> generatorColumn;

    @FXML
    private TableColumn<GeneratedSentence, String> generatedAtColumn;

    private Storage storage;
    private boolean loading;

    @FXML
    private void initialize() {
        sentencesTable.setPlaceholder(new Label("No sentences generated yet."));
        sentenceColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().sentence()));
        generatorColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().generator()));
        generatedAtColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(GENERATED_AT_FORMAT.format(cell.getValue().generatedAt())));
    }

    /**
     * @param storage - where generated sentences are read from
     */
    void connect(Storage storage) {
        this.storage = storage;
    }

    /**
     * Reloads the table off the JavaFX thread. A click while a reload is
     * running is ignored.
     */
    void refresh() {
        if (loading) {
            return;
        }

        Task<List<GeneratedSentence>> task = new Task<>() {
            @Override
            protected List<GeneratedSentence> call() throws IOException {
                return storage.loadGeneratedSentences();
            }
        };

        task.setOnSucceeded(event -> {
            loading = false;
            sentencesTable.getItems().setAll(task.getValue());
            statusLabel.setText(String.format(storage.databaseProblem() == null
                    ? "Sentences in the database: %,d."
                    : "Database unavailable. Sentences kept on this computer: %,d.", task.getValue().size()));
        });

        task.setOnFailed(event -> {
            loading = false;
            statusLabel.setText("Could not load sentences: " + ImportController.describe(task.getException()));
        });

        loading = true;
        statusLabel.setText("Loading sentences...");
        ImportController.runInBackground(task, "history-load");
    }
}
