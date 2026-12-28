package in.ac.ap.acms.search;

import java.util.ArrayList;
import java.util.List;

/** Cuts a document into overlapping passages, preferring to break at paragraphs, then sentences, then spaces. */
public final class PassageSplitter {
    public record Page(Integer number, String text) {
    }

    /** Positions count characters in the pages joined with blank lines. */
    public record Passage(int number, int start, int end, Integer pageFrom, Integer pageTo, String text) {
    }

    private static final String PAGE_BREAK = "\n\n";
    private final int size;
    private final int overlap;

    public PassageSplitter(int size, int overlap) {
        if (size < 50 || overlap < 0 || overlap > size / 2)
            throw new IllegalArgumentException("Passage size must be at least 50, and the overlap at most half of it");
        this.size = size;
        this.overlap = overlap;
    }

    public List<Passage> split(List<Page> pages) {
        StringBuilder joined = new StringBuilder();
        List<Integer> pageStarts = new ArrayList<>();
        for (Page page : pages) {
            if (!joined.isEmpty()) joined.append(PAGE_BREAK);
            pageStarts.add(joined.length());
            joined.append(page.text());
        }
        String text = joined.toString();
        List<Passage> passages = new ArrayList<>();
        int start = skipSpaces(text, 0);
        while (start < text.length()) {
            int end = findEnd(text, start);
            int trimmedEnd = end;
            while (trimmedEnd > start && Character.isWhitespace(text.charAt(trimmedEnd - 1))) trimmedEnd--;
            passages.add(new Passage(passages.size() + 1, start, trimmedEnd, pageAt(pages, pageStarts, start),
                    pageAt(pages, pageStarts, trimmedEnd - 1), text.substring(start, trimmedEnd)));
            if (skipSpaces(text, end) >= text.length()) break;
            start = nextStart(text, start, end);
        }
        return passages;
    }

    private int findEnd(String text, int start) {
        int limit = start + size;
        if (limit >= text.length()) return text.length();
        int earliest = start + size / 2;
        for (String separator : new String[]{"\n\n", "\n", ". ", "? ", "! ", " "}) {
            int at = text.lastIndexOf(separator, limit - separator.length());
            if (at >= earliest) return at + separator.length();
        }
        return Character.isLowSurrogate(text.charAt(limit)) ? limit - 1 : limit;
    }

    /** Steps back by the overlap, then forward to the start of a sentence, or of a word if no sentence starts there. */
    private int nextStart(String text, int previousStart, int end) {
        int at = Math.max(end - overlap, previousStart + 1);
        for (int i = at; i < end - 1; i++)
            if (text.charAt(i - 1) == '\n' || (Character.isWhitespace(text.charAt(i)) && ".?!".indexOf(text.charAt(i - 1)) >= 0))
                return skipSpaces(text, i);
        while (at < end && !Character.isWhitespace(text.charAt(at - 1))) at++;
        return skipSpaces(text, at);
    }

    private static int skipSpaces(String text, int at) {
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
        return at;
    }

    private static Integer pageAt(List<Page> pages, List<Integer> starts, int position) {
        int index = 0;
        while (index + 1 < starts.size() && starts.get(index + 1) <= position) index++;
        return pages.get(index).number();
    }
}
