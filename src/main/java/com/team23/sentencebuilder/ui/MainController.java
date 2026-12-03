package com.team23.sentencebuilder.ui;

import javafx.fxml.FXML;
import javafx.scene.control.Tab;

/**
 * Controller of the main window. Hands the other tabs the Import tab's
 * storage and counts, so every tab reads and saves the same database data.
 */
public class MainController {
    @FXML
    private Tab importTab;

    @FXML
    private Tab historyTab;

    @FXML
    private Tab reportsTab;

    @FXML
    private ReportsController reportsPaneController;

    @FXML
    private ImportController importPaneController;

    @FXML
    private GenerateController generatePaneController;

    @FXML
    private BatchController batchPaneController;

    @FXML
    private AutocompleteController autocompletePaneController;

    @FXML
    private HistoryController historyPaneController;

    @FXML
    private void initialize() {
        importPaneController.connect(importTab.selectedProperty(), autocompletePaneController.unsavedProperty());
        generatePaneController.connect(importPaneController::counts, importPaneController.storage());
        batchPaneController.connect(importPaneController::counts, importPaneController.storage());
        autocompletePaneController.connect(importPaneController);
        historyPaneController.connect(importPaneController.storage());
        reportsPaneController.connect(importPaneController, reportsTab.selectedProperty());
    }

    @FXML
    private void onHistorySelectionChanged() {
        if (historyTab.isSelected()) {
            historyPaneController.refresh();
        }
    }
}
