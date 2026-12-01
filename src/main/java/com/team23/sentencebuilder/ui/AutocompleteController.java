package com.team23.sentencebuilder.ui;

import com.team23.sentencebuilder.database.SQLTables;
import com.team23.sentencebuilder.logic.AutocompleteSession;
import com.team23.sentencebuilder.logic.CorpusCounts;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.layout.FlowPane;

import java.io.IOException;
import java.util.List;

/** Composes text one word at a time and saves the learned transitions in order. */
public class AutocompleteController {
    @FXML
    private TextArea completedText;

    @FXML
    private TextField draftField;

    @FXML
    private Label suggestionLabel;

    @FXML
    private FlowPane suggestionPane;

    @FXML
    private Label statusLabel;

    @FXML
    private Button retryButton;

    private final AutocompleteSession session = new AutocompleteSession(SQLTables.MAX_WORD_LENGTH);
    private final BooleanProperty unsaved = new SimpleBooleanProperty(false);
    private CorpusCounts pending = new CorpusCounts();
    private CorpusCounts saving = new CorpusCounts();
    private CorpusCounts currentCorpus;
    private ImportController corpus;

    @FXML
    private void initialize() {
        retryButton.managedProperty().bind(retryButton.visibleProperty());
        draftField.setTextFormatter(new TextFormatter<>(this::commitDraft));
    }

    void connect(ImportController corpus) {
        this.corpus = corpus;
        currentCorpus = corpus.counts();
        ReadOnlyBooleanProperty ready = corpus.readyProperty();
        draftField.disableProperty().bind(ready.not());
        suggestionPane.disableProperty().bind(ready.not().or(draftField.textProperty().isNotEmpty()));
        ready.addListener((observable, wasReady, isReady) -> {
            if (isReady) {
                corpusReady();
            }
        });
        if (ready.get()) {
            corpusReady();
        }
    }

    ReadOnlyBooleanProperty unsavedProperty() {
        return unsaved;
    }

    private void corpusReady() {
        if (currentCorpus != corpus.counts()) {
            currentCorpus = corpus.counts();
            session.reset();
            completedText.clear();
            draftField.clear();
            statusLabel.setText("");
        }
        refreshSuggestions();
    }

    private TextFormatter.Change commitDraft(TextFormatter.Change change) {
        if (!change.isContentChange()) {
            return change;
        }
        String text = change.getControlNewText();
        AutocompleteSession.Commit commit = session.commit(text);
        if (commit.length() == 0) {
            return change;
        }

        completedText.appendText(text.substring(0, commit.length()));
        int caret = Math.max(0, change.getCaretPosition() - commit.length());
        change.setRange(0, change.getControlText().length());
        change.setText(text.substring(commit.length()));
        change.selectRange(caret, caret);

        if (!commit.counts().isEmpty()) {
            pending.merge(commit.counts());
            unsaved.set(true);
            if (!retryButton.isVisible()) {
                savePending();
            }
        }
        refreshSuggestions();
        return change;
    }

    private void refreshSuggestions() {
        suggestionPane.getChildren().clear();
        if (completedText.getText().isBlank()) {
            suggestionLabel.setText("");
            return;
        }
        List<String> words = session.suggestions(currentCorpus, saving, pending);
        suggestionLabel.setText(words.isEmpty() ? "No next words learned here yet." : "Next words");
        for (String word : words) {
            Button suggestion = new Button(word);
            suggestion.setOnAction(event -> choose(word));
            suggestionPane.getChildren().add(suggestion);
        }
    }

    private void choose(String word) {
        String text = completedText.getText();
        boolean needsSpace = !text.isEmpty() && !Character.isWhitespace(text.codePointBefore(text.length()));
        draftField.replaceText(0, 0, (needsSpace ? " " : "") + word + " ");
        draftField.requestFocus();
    }

    @FXML
    private void savePending() {
        if (!saving.isEmpty() || pending.isEmpty()) {
            return;
        }
        CorpusCounts batch = pending;
        saving = batch;
        pending = new CorpusCounts();
        retryButton.setVisible(false);
        statusLabel.setText("Saving learned words…");

        Task<CorpusCounts> task = new Task<>() {
            @Override
            protected CorpusCounts call() throws IOException {
                return corpus.storage().saveCounts(batch);
            }
        };
        task.setOnSucceeded(event -> {
            corpus.mergeLearnedCounts(task.getValue());
            saving = new CorpusCounts();
            unsaved.set(!pending.isEmpty());
            statusLabel.setText(corpus.storage().databaseProblem() == null
                    ? "Learned words saved."
                    : "Learned words saved on this computer.");
            savePending();
        });
        task.setOnFailed(event -> {
            pending.merge(batch);
            saving = new CorpusCounts();
            statusLabel.setText("Could not save learned words: " + ImportController.describe(task.getException()));
            retryButton.setVisible(true);
        });
        ImportController.runInBackground(task, "autocomplete-save");
    }
}
