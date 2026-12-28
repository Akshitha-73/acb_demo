package in.ac.ap.acms;

import in.ac.ap.acms.search.PassageSplitter;
import in.ac.ap.acms.search.PassageSplitter.Page;
import in.ac.ap.acms.search.PassageSplitter.Passage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class PassageSplitterTest {
    private final PassageSplitter splitter = new PassageSplitter(100, 30);

    @Test
    void shortDocumentIsOnePassage() {
        List<Passage> passages = splitter.split(List.of(new Page(1, "The notes were found in a drawer.")));
        assertThat(passages).singleElement().satisfies(p -> {
            assertThat(p.text()).isEqualTo("The notes were found in a drawer.");
            assertThat(p.pageFrom()).isEqualTo(1);
        });
    }

    @Test
    void emptyDocumentHasNoPassages() {
        assertThat(splitter.split(List.of())).isEmpty();
        assertThat(splitter.split(List.of(new Page(1, "  \n ")))).isEmpty();
    }

    @Test
    void longDocumentOverlapsAndLosesNothing() {
        String text = IntStream.range(0, 80).mapToObj(i -> "word" + i).collect(Collectors.joining(" "));
        List<Passage> passages = splitter.split(List.of(new Page(1, text)));
        assertThat(passages).hasSizeGreaterThan(4).allMatch(p -> p.text().length() <= 100);
        for (int i = 0; i < passages.size(); i++) {
            Passage p = passages.get(i);
            assertThat(p.text()).isEqualTo(text.substring(p.start(), p.end())).startsWith("word");
            if (i > 0) assertThat(p.start()).isGreaterThan(passages.get(i - 1).start()).isLessThan(passages.get(i - 1).end());
        }
        assertThat(passages.getLast().end()).isEqualTo(text.length());
    }

    @Test
    void overlapStartsAtASentence() {
        String text = "The team left the office early in the morning. The trap was laid at noon. The notes were found in a drawer. The sample was sealed.";
        assertThat(splitter.split(List.of(new Page(1, text)))).hasSizeGreaterThan(1).allMatch(p -> p.text().startsWith("The "));
    }

    @Test
    void remembersPages() {
        List<Passage> passages = splitter.split(List.of(new Page(1, "a".repeat(80)), new Page(2, "b".repeat(80)), new Page(3, "c".repeat(80))));
        assertThat(passages.getFirst().pageFrom()).isEqualTo(1);
        assertThat(passages.getLast().pageTo()).isEqualTo(3);
    }

    @Test
    void textWithoutSpacesStillEnds() {
        assertThat(splitter.split(List.of(new Page(1, "x".repeat(1000))))).hasSizeBetween(10, 20);
    }

    @Test
    void splitsTeluguBetweenWords() {
        String text = "నేను అనుమతి కార్యాలయంలో పని చేస్తున్నాను. ".repeat(6).trim();
        List<String> words = List.of(text.split("\\s+"));
        assertThat(splitter.split(List.of(new Page(1, text)))).hasSizeGreaterThan(1)
                .allSatisfy(p -> assertThat(words).contains(p.text().split("\\s+")));
    }
}
