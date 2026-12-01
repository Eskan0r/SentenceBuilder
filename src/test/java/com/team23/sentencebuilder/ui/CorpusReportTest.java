package com.team23.sentencebuilder.ui;

import com.team23.sentencebuilder.logic.CorpusCounts;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CorpusReportTest {
    @Test
    void reportsBoundariesAndBothDirectionsWithoutCountingBoundaryMarkersAsWords() {
        CorpusCounts counts = new CorpusCounts();
        counts.addSentence(List.of("the", "cat", "sat"));
        counts.addSentence(List.of("the", "cat", "ran"));
        counts.addSentence(List.of("a", "cat", "sat"));
        CorpusReport report = CorpusReport.from(counts);
        assertEquals(9, report.words());
        assertEquals(3, report.sentences());
        assertEquals(4, report.pairs());
        assertEquals(5, report.rows().size());
        assertEquals(new WordRow("cat", 3, 0, 0), report.rows().getFirst());
        assertEquals(List.of(new CorpusReport.Neighbor("sat", 2), new CorpusReport.Neighbor("ran", 1)),
                report.neighbors("cat", false));
        assertEquals(List.of(new CorpusReport.Neighbor("the", 2), new CorpusReport.Neighbor("a", 1)),
                report.neighbors("cat", true));
        assertTrue(report.neighbors("sat", false).isEmpty());
        assertTrue(report.neighbors("unknown", true).isEmpty());
    }

    @Test
    void viewsSeparateStartersEndersAndWordsThatNeverStart() {
        WordRow middle = new WordRow("cat", 3, 0, 0);
        WordRow both = new WordRow("hello", 2, 1, 1);
        assertTrue(ReportsController.View.NEVER_START.includes(middle));
        assertFalse(ReportsController.View.STARTERS.includes(middle));
        assertTrue(ReportsController.View.STARTERS.includes(both));
        assertTrue(ReportsController.View.ENDERS.includes(both));
        assertFalse(ReportsController.View.NEVER_START.includes(both));
    }

    @Test
    void emptyCorpusAndCsvAreWellDefinedAndQuotesAreEscaped() {
        CorpusReport report = CorpusReport.from(new CorpusCounts());
        assertEquals(0, report.words());
        assertEquals(0, report.sentences());
        assertTrue(report.rows().isEmpty());
        assertEquals("Word,Occurrences,Sentence starts,Sentence ends\r\n\"a\"\"b\",2,1,0\r\n",
                CorpusReport.csv(List.of(new WordRow("a\"b", 2, 1, 0))));
    }
}
