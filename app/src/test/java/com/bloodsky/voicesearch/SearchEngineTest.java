package com.bloodsky.voicesearch;

import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class SearchEngineTest {
    private DocumentReader.Passage p(String source, String question) {
        return new DocumentReader.Passage(source, "test", question);
    }
    private SearchEngine.Index index(DocumentReader.Passage... passages) {
        return new SearchEngine.Index(Arrays.asList(passages));
    }
    @Test public void exactQuestionRanksFirst() {
        DocumentReader.Passage exact = p(ExamBank.ACTIVE, "Когда проводится проверка знаний?");
        DocumentReader.Passage longer = p(ExamBank.ACTIVE, "Когда проводится проверка знаний работников?");
        assertSame(exact, index(longer, exact).search(exact.text, () -> false).get(0).p);
    }
    @Test public void negationAndNumbersDoNotSwapBankAnswers() {
        DocumentReader.Passage correct = p(ExamBank.ACTIVE, "Что запрещено выполнять при напряжении 1000 В?");
        DocumentReader.Passage opposite = p(ExamBank.ACTIVE, "Что разрешено выполнять при напряжении 1000 В?");
        DocumentReader.Passage different = p(ExamBank.ACTIVE, "Что запрещено выполнять при напряжении 500 В?");
        List<SearchEngine.Hit> hits = index(opposite, different, correct).search(correct.text, () -> false);
        assertEquals(1, hits.size());
        assertSame(correct, hits.get(0).p);
    }
    @Test public void typoNearBeginningStillFindsQuestion() {
        DocumentReader.Passage expected = p(ExamBank.ACTIVE, "Заземление оборудования");
        assertSame(expected, index(expected).search("Баземление оборудования", () -> false).get(0).p);
    }
    @Test public void normalizationAndSpeechCleanup() {
        assertEquals("пуэ узо елка", SearchEngine.norm("П У Э, У З О, ёлка"));
        assertEquals("Проверка знаний", SearchEngine.cleanQuery("Ну, вопрос номер 15: Проверка знаний"));
    }
    @Test public void activeBankWinsEqualScores() {
        DocumentReader.Passage archive = p(ExamBank.ARCHIVE, "Проверка знаний");
        DocumentReader.Passage active = p(ExamBank.ACTIVE, archive.text);
        assertSame(active, index(archive, active).search(active.text, () -> false).get(0).p);
    }
    @Test public void emptyAndCancelledSearchReturnNothing() {
        SearchEngine.Index idx = index(p(ExamBank.ACTIVE, "Проверка знаний"));
        assertTrue(idx.search("  ", () -> false).isEmpty());
        assertTrue(idx.search("Проверка", () -> true).isEmpty());
    }
}
