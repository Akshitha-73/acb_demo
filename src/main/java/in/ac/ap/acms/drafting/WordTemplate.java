package in.ac.ap.acms.drafting;

import in.ac.ap.acms.Problem;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.*;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlException;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;
import org.springframework.http.HttpStatus;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A Word file whose layout is kept: a template, or a document that was started from one. Only text is changed. Fonts, tables, pictures, headers and footers stay.
 * Paragraphs are counted in a fixed order: the text with its tables, then headers, then footers. The page edits only simple paragraphs and tables of the text. Everything else is "fixed".
 */
final class WordTemplate {
    static final int MOST_BYTES = 5 * 1024 * 1024;
    private static final int MOST_PARTS = 1000;
    private static final long MOST_UNPACKED = 80L * 1024 * 1024;
    private static final String MAIN = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml", W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    /** Fields of Word that fetch or run something. */
    private static final Pattern OUTSIDE = Pattern.compile("(?i)\\b(?:INCLUDETEXT|INCLUDEPICTURE|IMPORT|DDE|DDEAUTO|LINK|RD|DATABASE|MACROBUTTON|MERGEFIELD|GOTOBUTTON)\\b");
    /** Stands in a draft until approval. When the file comes back from the writer, it becomes the field again. */
    static final String NO_SIGNATURE = "Signatory: not confirmed yet", NO_NUMBER = "(number given at approval)";
    private static final Pattern BLANK = Pattern.compile("(?:[\\s._…‥\\-–—]|\\[[^\\]]{0,60}]|<[^>]{0,60}>)*");
    private static final Pattern END_BLANK = Pattern.compile("(?:\\s*(?:[._…‥]{3,}|_{2,}|\\[[^\\]]{0,60}]|<[^>]{0,60}>))*\\s*$");

    private WordTemplate() {
    }

    // ---------- Is it safe? ----------

    private static Problem refuse(String code, String message) {
        return new Problem(HttpStatus.BAD_REQUEST, code, message);
    }

    /** Looks at the content, never at the name. Refuses everything that is not a plain Word file, and macros, embedded files and links to the outside. */
    static void requireSafe(byte[] file) {
        Problem notWord = refuse("template_not_word", "This is not a Word file (.docx). Old .doc files, templates (.dotx) and files with a password cannot be used.");
        if (file.length > MOST_BYTES) throw new Problem(HttpStatus.CONTENT_TOO_LARGE, "template_too_large", "The Word file is larger than 5 MB");
        if (file.length < 4 || file[0] != 'P' || file[1] != 'K') throw notWord;
        boolean main = false, document = false;
        long unpacked = 0;
        int parts = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                ByteArrayOutputStream content = new ByteArrayOutputStream();
                byte[] part = new byte[16384];
                for (int n; (n = zip.read(part)) > 0; ) {
                    if ((unpacked += n) > MOST_UNPACKED) throw notWord;
                    content.write(part, 0, n);
                }
                if (++parts > MOST_PARTS || name.contains("..")) throw notWord;
                if (name.contains("vbaproject") || name.contains("vbadata") || name.contains("activex")) throw refuse("template_macros", "This Word file has macros. Save it as a plain .docx file without macros.");
                if (name.contains("/embeddings/") || name.contains("/afchunk") || name.endsWith(".html") || name.endsWith(".mht") || name.endsWith(".bin") && !name.contains("printersettings")) throw refuse("template_embedded", "This Word file has another file inside it. Remove the embedded object.");
                if (!name.endsWith(".xml") && !name.endsWith(".rels")) continue;
                byte[] xml = content.toByteArray();
                if (name.endsWith(".rels")) requireNoLinks(xml);
                else if (name.equals("[content_types].xml")) {
                    String types = new String(xml, java.nio.charset.StandardCharsets.UTF_8);
                    if (types.contains("macroEnabled") || types.contains("vbaProject")) throw refuse("template_macros", "This Word file has macros. Save it as a plain .docx file without macros.");
                    main = types.contains(MAIN);
                } else if (name.startsWith("word/")) {
                    document |= name.equals("word/document.xml");
                    if (OUTSIDE.matcher(instructions(xml)).find()) throw refuse("template_outside_links", "This Word file fetches content from outside. Remove links to other files, pictures on the internet and data sources.");
                }
            }
        } catch (IOException | XMLStreamException | IllegalArgumentException e) {
            throw notWord;
        }
        if (!main || !document) throw notWord;
        try (XWPFDocument opened = open(file)) {
            if (opened.getDocument().xmlText().contains("w:altChunk")) throw notWord;
        } catch (IOException e) {
            throw notWord;
        }
    }

    private static XMLStreamReader reader(byte[] xml) throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, true);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return factory.createXMLStreamReader(new ByteArrayInputStream(xml));
    }

    private static int next(XMLStreamReader in) throws XMLStreamException {
        int event = in.next();
        // Word never writes one, and it can be used to read other files.
        if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) throw new XMLStreamException("DTD");
        return event;
    }

    private static void requireNoLinks(byte[] xml) throws XMLStreamException {
        XMLStreamReader in = reader(xml);
        while (in.hasNext()) {
            if (next(in) != XMLStreamConstants.START_ELEMENT || !in.getLocalName().equals("Relationship")) continue;
            boolean mail = Objects.toString(in.getAttributeValue(null, "Target"), "").toLowerCase(Locale.ROOT).startsWith("mailto:") && Objects.toString(in.getAttributeValue(null, "Type"), "").endsWith("/hyperlink");
            if ("External".equalsIgnoreCase(in.getAttributeValue(null, "TargetMode")) && !mail) throw refuse("template_outside_links", "This Word file fetches content from outside. Remove links to other files, pictures on the internet and data sources.");
        }
    }

    private static String instructions(byte[] xml) throws XMLStreamException {
        StringBuilder text = new StringBuilder();
        XMLStreamReader in = reader(xml);
        boolean inside = false;
        while (in.hasNext()) {
            int event = next(in);
            if (event == XMLStreamConstants.START_ELEMENT) {
                inside = in.getLocalName().equals("instrText");
                if (in.getLocalName().equals("fldSimple")) text.append(' ').append(in.getAttributeValue(W, "instr")).append(' ');
                if (in.getLocalName().equals("fldChar")) text.append(' ');
            } else if (event == XMLStreamConstants.END_ELEMENT) inside = false;
            else if (inside && event == XMLStreamConstants.CHARACTERS) text.append(in.getText());
        }
        return text.toString();
    }

    private static XWPFDocument open(byte[] file) {
        try {
            return new XWPFDocument(new ByteArrayInputStream(file));
        } catch (IOException | RuntimeException e) {
            throw refuse("template_not_word", "This is not a Word file (.docx). Old .doc files, templates (.dotx) and files with a password cannot be used.");
        }
    }

    private static byte[] bytes(XWPFDocument file) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            file.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] change(byte[] file, java.util.function.Consumer<XWPFDocument> change) {
        try (XWPFDocument document = open(file)) {
            change.accept(document);
            return bytes(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static <T> T read(byte[] file, Function<XWPFDocument, T> read) {
        try (XWPFDocument document = open(file)) {
            return read.apply(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------- Paragraphs in their order ----------

    private static List<XWPFParagraph> paragraphs(XWPFDocument file) {
        List<XWPFParagraph> all = new ArrayList<>();
        add(file.getBodyElements(), all);
        file.getHeaderList().forEach(h -> add(h.getBodyElements(), all));
        file.getFooterList().forEach(f -> add(f.getBodyElements(), all));
        return all;
    }

    private static void add(List<IBodyElement> elements, List<XWPFParagraph> all) {
        for (IBodyElement e : elements) {
            if (e instanceof XWPFParagraph p) all.add(p);
            else if (e instanceof XWPFTable t) t.getRows().forEach(r -> r.getTableCells().forEach(c -> add(c.getBodyElements(), all)));
        }
    }

    /** One character for each letter, tab or line break. at: the element of Word that holds it. Tabs and special spaces read as a space, as in the page. */
    private record Letters(String text, List<CTText> at, List<Integer> index) {
        static Letters of(XWPFParagraph p) {
            StringBuilder text = new StringBuilder();
            List<CTText> at = new ArrayList<>();
            List<Integer> index = new ArrayList<>();
            for (XWPFRun run : p.getRuns()) read(run.getCTR(), text, at, index);
            return new Letters(text.toString(), at, index);
        }

        static void read(CTR run, StringBuilder text, List<CTText> at, List<Integer> index) {
            try (XmlCursor c = run.newCursor()) {
                if (!c.toFirstChild()) return;
                do {
                    if (c.getObject() instanceof CTText t && c.getName().getLocalPart().equals("t")) {
                        String value = Objects.toString(t.getStringValue(), "");
                        for (int i = 0; i < value.length(); i++) {
                            char letter = value.charAt(i);
                            text.append(letter == '\u00a0' || Character.isISOControl(letter) ? ' ' : letter);
                            at.add(t);
                            index.add(i);
                        }
                    } else {
                        String name = c.getName().getLocalPart();
                        if (!Set.of("tab", "br", "cr", "noBreakHyphen").contains(name)) continue;
                        text.append(name.equals("tab") ? ' ' : name.equals("noBreakHyphen") ? '-' : '\n');
                        at.add(null);
                        index.add(0);
                    }
                } while (c.toNextSibling());
            }
        }
    }

    private static String text(XWPFParagraph p) {
        return Letters.of(p).text();
    }

    /** Only text, tabs and line breaks: no picture, link, page number, comment or tracked change. */
    private static boolean isSimple(XWPFParagraph p) {
        try (XmlCursor c = p.getCTP().newCursor()) {
            if (!c.toFirstChild()) return true;
            do {
                String name = c.getName().getLocalPart();
                if (name.equals("r")) {
                    try (XmlCursor r = c.getObject().newCursor()) {
                        if (r.toFirstChild()) do {
                            if (!Set.of("rPr", "t", "tab", "br", "cr", "noBreakHyphen", "lastRenderedPageBreak").contains(r.getName().getLocalPart())) return false;
                            if (r.getObject() instanceof CTBr b && b.isSetType() && b.getType() != STBrType.TEXT_WRAPPING) return false;
                        } while (r.toNextSibling());
                    }
                } else if (!Set.of("pPr", "bookmarkStart", "bookmarkEnd", "proofErr").contains(name)) return false;
            } while (c.toNextSibling());
        }
        return true;
    }

    // ---------- Fields ----------

    /** Which fields the file uses. A field that cannot be filled comes with the reason, as the end of a label code. */
    record Checked(Set<String> fields, Map<String, String> problems) {
    }

    static Checked check(byte[] file, DraftType type) {
        return read(file, document -> {
            Set<String> fields = new LinkedHashSet<>();
            Map<String, String> problems = new LinkedHashMap<>();
            List<XWPFParagraph> all = paragraphs(document);
            for (XWPFParagraph p : all) {
                String text = text(p);
                for (Matcher any = TemplateFields.ANY.matcher(text); any.find(); ) {
                    Matcher field = TemplateFields.FIELD.matcher(any.group());
                    if (!field.matches()) {
                        problems.put(any.group(), "field_unknown");
                        continue;
                    }
                    String code = TemplateFields.code(field.group(1)), problem = TemplateFields.problem(type, code);
                    fields.add(code);
                    if (problem != null) problems.put(code, problem);
                    else if (code.startsWith("ai_") && (!text.strip().equals(any.group()) || p.getPart() != document || p.getBody().getPartType() != BodyType.DOCUMENT || !isSimple(p))) problems.put(code, "field_alone");
                }
            }
            // Text boxes, notes and comments are not among the paragraphs above.
            for (String line : raw(file)) for (Matcher any = TemplateFields.ANY.matcher(line); any.find(); ) {
                Matcher field = TemplateFields.FIELD.matcher(any.group());
                String code = field.matches() ? TemplateFields.code(field.group(1)) : any.group();
                if (!fields.contains(code) && !problems.containsKey(code)) problems.put(code, "field_place");
            }
            for (String code : fields) if (code.startsWith("ai_") && all.stream().filter(p -> text(p).contains("{{") && fieldsIn(text(p)).contains(code)).count() > 1) problems.putIfAbsent(code, "field_twice");
            return new Checked(fields, problems);
        });
    }

    private static List<String> fieldsIn(String text) {
        List<String> found = new ArrayList<>();
        for (Matcher m = TemplateFields.FIELD.matcher(text); m.find(); ) found.add(TemplateFields.code(m.group(1)));
        return found;
    }

    /** A place for a case detail in a file without fields. before: the words that ask for it. */
    record Suggestion(int at, String field, String before) {
    }

    /** By fixed rules, without AI: "Name of the accused: ........", an empty table cell after "District", or an empty line after "Facts of the case". */
    static List<Suggestion> suggestions(byte[] file, DraftType type) {
        return read(file, document -> {
            List<Suggestion> found = new ArrayList<>();
            List<XWPFParagraph> all = paragraphs(document);
            Set<Integer> taken = new HashSet<>();
            Set<String> used = new HashSet<>();
            for (int i = 0; i < all.size(); i++) {
                String text = text(all.get(i)).strip(), label = END_BLANK.matcher(text).replaceFirst("").strip();
                if (label.isEmpty() || taken.contains(i)) continue;
                Optional<String> field = TemplateFields.asked(type, label);
                if (field.isEmpty()) continue;
                boolean next = i + 1 < all.size() && all.get(i + 1).getPart() == all.get(i).getPart() && BLANK.matcher(text(all.get(i + 1))).matches() && isSimple(all.get(i + 1));
                int at = !text.equals(label) ? i : next ? i + 1 : label.matches("(?s).*[:–-]") ? i : -1;
                boolean ai = field.get().startsWith("ai_");
                if (at < 0 || !isSimple(all.get(at)) || ai && (at == i || all.get(at).getBody().getPartType() != BodyType.DOCUMENT) || ai && !used.add(field.get())) continue;
                taken.add(at);
                found.add(new Suggestion(at, field.get(), label));
            }
            return found;
        });
    }

    /** The file with fields at the confirmed places. The uploaded file itself is never changed. */
    static byte[] place(byte[] file, Map<Integer, String> places) {
        if (places.isEmpty()) return file;
        return change(file, document -> {
            List<XWPFParagraph> all = paragraphs(document);
            places.forEach((at, field) -> {
                if (at < 0 || at >= all.size() || !isSimple(all.get(at))) throw refuse("template_place", "This place is not in the file. Open the template again.");
                XWPFParagraph p = all.get(at);
                String text = text(p), label = BLANK.matcher(text).matches() ? "" : END_BLANK.matcher(text).replaceFirst("");
                replace(p, label.length(), text.length(), (label.isEmpty() ? "" : " ") + "{{" + field + "}}");
            });
        });
    }

    /** The file with the case details. keys: the paragraphs that the AI can write, by their number. */
    record Filled(byte[] file, Map<Integer, String> keys) {
    }

    /** values: the lines of a field. Late fields stay. */
    static Filled fill(byte[] file, DraftType type, Function<String, List<String>> values) {
        Map<Integer, String> keys = new HashMap<>();
        byte[] filled = change(file, document -> {
            List<XWPFParagraph> all = paragraphs(document);
            for (int i = 0; i < all.size(); i++) {
                XWPFParagraph p = all.get(i);
                String whole = text(p);
                List<int[]> found = new ArrayList<>();
                List<String> written = new ArrayList<>();
                for (Matcher m = TemplateFields.FIELD.matcher(whole); m.find(); ) {
                    String code = TemplateFields.code(m.group(1));
                    if (TemplateFields.isLate(code) || TemplateFields.problem(type, code) != null) continue;
                    Optional<DraftText.Section> section = TemplateFields.section(type, code);
                    boolean alone = whole.strip().equals(m.group());
                    if (section.isPresent()) keys.put(i, section.get().key());
                    found.add(new int[]{m.start(), m.end()});
                    written.add(section.map(s -> Blocks.toBeCompleted(s.missing())).orElseGet(() -> String.join(alone ? "\n" : "; ", values.apply(code))));
                }
                // From the end, so that the earlier positions stay right.
                for (int k = found.size() - 1; k >= 0; k--) replace(p, found.get(k)[0], found.get(k)[1], written.get(k));
            }
        });
        return new Filled(filled, keys);
    }

    /** Puts text in the place of the letters from..to. The new text looks like the letter where it begins. Everything around it keeps its own look. */
    private static void replace(XWPFParagraph p, int from, int to, String text) {
        Letters letters = Letters.of(p);
        CTText first = null;
        int at = 0;
        for (int i = from; i < to && first == null; i++) if (letters.at().get(i) != null) {
            first = letters.at().get(i);
            at = letters.index().get(i);
        }
        if (first == null && from > 0 && letters.at().get(from - 1) != null) {
            first = letters.at().get(from - 1);
            at = letters.index().get(from - 1) + 1;
        }
        if (first == null && from < letters.at().size() && letters.at().get(from) != null) {
            first = letters.at().get(from);
            at = letters.index().get(from);
        }
        Map<CTText, BitSet> gone = new IdentityHashMap<>();
        for (int i = from; i < to; i++) if (letters.at().get(i) != null) gone.computeIfAbsent(letters.at().get(i), x -> new BitSet()).set(letters.index().get(i));
        XWPFRun run;
        String before = "", after = "";
        if (first != null) {
            String old = first.getStringValue();
            BitSet drop = gone.getOrDefault(first, new BitSet());
            StringBuilder left = new StringBuilder(), right = new StringBuilder();
            for (int i = 0; i < old.length(); i++) if (!drop.get(i)) (i < at ? left : right).append(old.charAt(i));
            before = left.toString();
            after = right.toString();
        }
        for (Map.Entry<CTText, BitSet> e : gone.entrySet()) {
            if (e.getKey() == first) continue;
            String old = e.getKey().getStringValue();
            StringBuilder rest = new StringBuilder();
            for (int i = 0; i < old.length(); i++) if (!e.getValue().get(i)) rest.append(old.charAt(i));
            set(e.getKey(), rest.toString());
        }
        if (first == null) {
            run = p.createRun();
            if (p.getCTP().getPPr() != null && p.getCTP().getPPr().isSetRPr()) look(run, p.getCTP().getPPr().getRPr());
            lines(run, text);
            return;
        }
        if (!text.contains("\n")) {
            set(first, before + text + after);
            return;
        }
        // Line breaks are elements of their own. They are put right after this text.
        String[] lines = text.split("\n", -1);
        set(first, before + lines[0]);
        try (XmlCursor c = first.newCursor()) {
            c.toEndToken();
            c.toNextToken();
            for (int i = 1; i < lines.length; i++) {
                c.beginElement("br", W);
                c.toNextToken();
                c.beginElement("t", W);
                c.insertAttributeWithValue(new javax.xml.namespace.QName("http://www.w3.org/XML/1998/namespace", "space"), "preserve");
                c.insertChars(lines[i] + (i == lines.length - 1 ? after : ""));
                c.toNextToken();
            }
        }
    }

    private static void set(CTText t, String text) {
        t.setStringValue(text);
        t.setSpace(org.apache.xmlbeans.impl.xb.xmlschema.SpaceAttribute.Space.PRESERVE);
    }

    private static void lines(XWPFRun run, String text) {
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) run.addBreak();
            run.setText(lines[i], i);
        }
    }

    private static void look(XWPFRun run, org.apache.xmlbeans.XmlObject from) {
        CTRPr look = run.getCTR().isSetRPr() ? run.getCTR().getRPr() : run.getCTR().addNewRPr();
        try {
            look.set(CTRPr.Factory.parse(from.xmlText()));
        } catch (XmlException e) {
            // Then it has the usual look of the paragraph.
        }
    }

    // ---------- The text for the page, and back ----------

    /** The paragraphs and tables that the page can edit. keys: see Filled. */
    static List<Map<String, Object>> blocks(byte[] file, Map<Integer, String> keys) {
        return read(file, document -> {
            Map<XWPFParagraph, Integer> numbers = numbers(document);
            List<Map<String, Object>> blocks = new ArrayList<>();
            int tables = 0;
            for (IBodyElement e : document.getBodyElements()) {
                if (e instanceof XWPFParagraph p) {
                    if (text(p).isBlank() || !isSimple(p)) continue;
                    Map<String, Object> block = new LinkedHashMap<>();
                    block.put("id", "p" + numbers.get(p));
                    block.put("type", isHeading(p) ? "heading" : "paragraph");
                    if (keys.containsKey(numbers.get(p))) block.put("key", keys.get(numbers.get(p)));
                    block.put("runs", runs(p));
                    blocks.add(block);
                } else if (e instanceof XWPFTable t && isPlain(t)) blocks.add(new LinkedHashMap<>(Map.of("id", "t" + tables++, "type", "table", "rows", t.getRows().stream().map(r -> r.getTableCells().stream().map(WordTemplate::cell).toList()).toList())));
                else if (e instanceof XWPFTable) tables++;
            }
            return blocks;
        });
    }

    private static Map<XWPFParagraph, Integer> numbers(XWPFDocument document) {
        Map<XWPFParagraph, Integer> numbers = new IdentityHashMap<>();
        List<XWPFParagraph> all = paragraphs(document);
        for (int i = 0; i < all.size(); i++) numbers.put(all.get(i), i);
        return numbers;
    }

    private static boolean isHeading(XWPFParagraph p) {
        String style = Objects.toString(p.getStyle(), "").toLowerCase(Locale.ROOT);
        return style.startsWith("heading") || style.startsWith("title") || text(p).strip().length() <= 80 && p.getRuns().stream().filter(r -> !r.text().isBlank()).allMatch(XWPFRun::isBold);
    }

    private static boolean isPlain(XWPFTable t) {
        return t.getNumberOfRows() <= 300 && t.getRows().stream().allMatch(r -> r.getTableCells().size() <= 12 && !r.getTableCells().isEmpty() && r.getTableCells().size() == r.getTableICells().size()
                && r.getTableCells().stream().allMatch(c -> c.getBodyElements().stream().allMatch(x -> x instanceof XWPFParagraph p && isSimple(p))));
    }

    private static List<Map<String, Object>> runs(XWPFParagraph p) {
        List<Map<String, Object>> runs = new ArrayList<>();
        for (XWPFRun r : p.getRuns()) {
            StringBuilder text = new StringBuilder();
            Letters.read(r.getCTR(), text, new ArrayList<>(), new ArrayList<>());
            add(runs, text.toString(), r.isBold());
        }
        return runs;
    }

    private static void add(List<Map<String, Object>> runs, String text, boolean bold) {
        if (text.isEmpty()) return;
        if (!runs.isEmpty() && runs.getLast().containsKey("b") == bold) {
            runs.getLast().put("t", runs.getLast().get("t") + text);
            return;
        }
        Map<String, Object> run = Blocks.run(text);
        if (bold) run.put("b", true);
        runs.add(run);
    }

    private static List<Map<String, Object>> cell(XWPFTableCell cell) {
        List<Map<String, Object>> all = new ArrayList<>();
        for (int i = 0; i < cell.getParagraphs().size(); i++) {
            if (i > 0) add(all, "\n", !all.isEmpty() && all.getLast().containsKey("b"));
            runs(cell.getParagraphs().get(i)).forEach(r -> add(all, (String) r.get("t"), r.containsKey("b")));
        }
        return all;
    }

    /** Whether two texts have the same paragraphs and tables. The words may differ. */
    static boolean sameLayout(List<Map<String, Object>> a, List<Map<String, Object>> b) {
        return shape(a).equals(shape(b));
    }

    private static List<Object> shape(List<Map<String, Object>> blocks) {
        return blocks.stream().<Object>map(b -> List.of(b.get("id"), b.get("type"), b.get("rows") instanceof List<?> rows ? rows.stream().map(r -> ((List<?>) r).size()).toList() : List.of())).toList();
    }

    /** What cannot be edited in the page: headers, footers, text boxes, notes, comments and paragraphs with pictures. The final check reads it too. */
    static String fixedText(byte[] file) {
        List<String> editable = new ArrayList<>();
        blocks(file, Map.of()).forEach(b -> Blocks.parts(b).forEach(p -> editable.addAll(Arrays.asList(Blocks.plain(p).split("\n")))));
        List<String> known = editable.stream().map(WordTemplate::tight).collect(Collectors.toCollection(ArrayList::new));
        List<String> rest = new ArrayList<>();
        for (String line : raw(file)) for (String part : line.split("\n")) if (!part.isBlank() && !known.remove(tight(part)) && !rest.contains(part.strip())) rest.add(part.strip());
        return String.join("\n", rest);
    }

    private static String tight(String text) {
        return text.replaceAll("[\\s\\u00a0]+", "");
    }

    /** One line for each paragraph of every part of the file, also of text that Word hides. */
    private static List<String> raw(byte[] file) {
        List<String> lines = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (!entry.getName().startsWith("word/") || !entry.getName().endsWith(".xml") || entry.getName().matches("word/(?:styles|settings|fontTable|webSettings|numbering)\\.xml|word/theme/.*")) continue;
                XMLStreamReader in = reader(zip.readAllBytes());
                Deque<StringBuilder> open = new ArrayDeque<>();
                boolean text = false;
                while (in.hasNext()) {
                    int event = next(in);
                    if (event == XMLStreamConstants.START_ELEMENT) {
                        String name = in.getLocalName();
                        if (name.equals("p") && W.equals(in.getNamespaceURI())) open.push(new StringBuilder());
                        text = name.equals("t") || name.equals("delText");
                        if (!open.isEmpty() && (name.equals("br") || name.equals("cr"))) open.peek().append('\n');
                        if (!open.isEmpty() && name.equals("tab") && W.equals(in.getNamespaceURI())) open.peek().append(' ');
                    } else if (event == XMLStreamConstants.END_ELEMENT) {
                        text = false;
                        if (in.getLocalName().equals("p") && W.equals(in.getNamespaceURI()) && !open.isEmpty()) lines.add(open.pop().toString());
                    } else if (event == XMLStreamConstants.CHARACTERS && text && !open.isEmpty()) open.peek().append(in.getText());
                }
            }
        } catch (IOException | XMLStreamException e) {
            throw refuse("template_not_word", "This is not a Word file (.docx). Old .doc files, templates (.dotx) and files with a password cannot be used.");
        }
        return lines;
    }

    /** The finished Word file. documentNo is null until approval: then every page says so. signature: name and rank, or null as long as the signatory has not agreed. */
    static byte[] write(byte[] file, List<Map<String, Object>> blocks, String documentNo, String signature) {
        return change(file, document -> {
            Map<Integer, XWPFParagraph> all = new HashMap<>();
            numbers(document).forEach((p, n) -> all.put(n, p));
            List<XWPFTable> tables = document.getTables();
            for (Map<String, Object> block : blocks) {
                int no = Integer.parseInt(((String) block.get("id")).substring(1));
                if (block.get("type").equals("table")) table(tables.get(no), block);
                else update(all.get(no), Blocks.parts(block).getFirst());
            }
            Set<String> used = new HashSet<>();
            for (XWPFParagraph p : paragraphs(document)) {
                String text = text(p);
                List<int[]> found = new ArrayList<>();
                List<String> written = new ArrayList<>();
                for (Matcher m = TemplateFields.FIELD.matcher(text); m.find(); ) {
                    String code = TemplateFields.code(m.group(1));
                    if (!TemplateFields.isLate(code)) continue;
                    used.add(code);
                    found.add(new int[]{m.start(), m.end()});
                    written.add(code.equals(TemplateFields.NUMBER) ? Objects.requireNonNullElse(documentNo, NO_NUMBER) : Objects.requireNonNullElse(signature, NO_SIGNATURE));
                }
                for (int k = found.size() - 1; k >= 0; k--) replace(p, found.get(k)[0], found.get(k)[1], written.get(k));
            }
            if (!used.contains(TemplateFields.SIGNATORY)) atTheEnd(document, Objects.requireNonNullElse(signature, NO_SIGNATURE));
            if (documentNo != null && !used.contains(TemplateFields.NUMBER)) atTheEnd(document, "Document number: " + documentNo);
            if (documentNo == null) markDraft(document);
            // The writer's computer leaves names in the properties of a file.
            var core = document.getProperties().getCoreProperties();
            core.setCreator("ACMS");
            core.setLastModifiedByUser("ACMS");
            core.setTitle("");
            core.setSubjectProperty("");
            core.setDescription("");
            core.setKeywords("");
            core.setCategory("");
            var custom = document.getProperties().getCustomProperties().getUnderlyingProperties();
            while (custom.sizeOfPropertyArray() > 0) custom.removeProperty(0);
            var more = document.getProperties().getExtendedProperties().getUnderlyingProperties();
            if (more.isSetCompany()) more.unsetCompany();
            if (more.isSetManager()) more.unsetManager();
        });
    }

    private static void atTheEnd(XWPFDocument document, String text) {
        XWPFParagraph p = document.createParagraph();
        p.setSpacingBefore(240);
        lines(p.createRun(), text);
    }

    private static void table(XWPFTable table, Map<String, Object> block) {
        List<?> rows = (List<?>) block.get("rows");
        for (int r = 0; r < rows.size(); r++) for (int c = 0; c < ((List<?>) rows.get(r)).size(); c++) {
            XWPFTableCell cell = table.getRow(r).getTableCells().get(c);
            @SuppressWarnings("unchecked") List<Map<String, Object>> wanted = (List<Map<String, Object>>) ((List<?>) rows.get(r)).get(c);
            if (Blocks.plain(wanted).equals(Blocks.plain(cell(cell))) && bold(wanted).equals(bold(cell(cell)))) continue;
            List<List<Map<String, Object>>> lines = split(wanted);
            List<XWPFParagraph> paragraphs = cell.getParagraphs();
            if (lines.size() == paragraphs.size() && paragraphs.stream().noneMatch(p -> text(p).contains("\n"))) for (int i = 0; i < lines.size(); i++) update(paragraphs.get(i), lines.get(i));
            else {
                update(paragraphs.getFirst(), wanted);
                paragraphs.stream().skip(1).forEach(p -> update(p, List.of()));
            }
        }
    }

    private static List<List<Map<String, Object>>> split(List<Map<String, Object>> runs) {
        List<List<Map<String, Object>>> lines = new ArrayList<>(List.of(new ArrayList<>()));
        for (Map<String, Object> run : runs) {
            String[] parts = ((String) run.get("t")).split("\n", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) lines.add(new ArrayList<>());
                add(lines.getLast(), parts[i], run.containsKey("b"));
            }
        }
        return lines;
    }

    /** For each letter whether it is bold. Spaces do not count, because nobody sees it. */
    private static String bold(List<Map<String, Object>> runs) {
        StringBuilder all = new StringBuilder();
        runs.forEach(r -> ((String) r.get("t")).chars().filter(x -> !Character.isWhitespace(x)).forEach(x -> all.append(r.containsKey("b") ? 'b' : '-')));
        return all.toString();
    }

    /** Changes only what differs, so the rest keeps its fonts. */
    private static void update(XWPFParagraph p, List<Map<String, Object>> wanted) {
        String old = text(p), text = Blocks.plain(wanted);
        List<Map<String, Object>> before = runs(p);
        if (old.equals(text) && bold(before).equals(bold(wanted))) return;
        int from = 0, end = 0;
        while (from < Math.min(old.length(), text.length()) && old.charAt(from) == text.charAt(from)) from++;
        while (end < Math.min(old.length(), text.length()) - from && old.charAt(old.length() - 1 - end) == text.charAt(text.length() - 1 - end)) end++;
        Letters letters = Letters.of(p);
        boolean onlyText = letters.at().subList(from, old.length() - end).stream().allMatch(Objects::nonNull);
        // Text typed on an empty line between two line breaks has no letter beside it to join.
        if (from == old.length() - end && from < old.length() && letters.at().get(from) == null && (from == 0 || letters.at().get(from - 1) == null)) onlyText = false;
        boolean allBold = bold(before).indexOf('-') < 0 && !before.isEmpty(), someBold = bold(before).indexOf('b') >= 0;
        // The page shows a heading in bold anyway and does not say so, and AI text is never bold.
        if (onlyText && !old.isEmpty() && (allBold || !someBold && bold(wanted).indexOf('b') < 0)) {
            replace(p, from, old.length() - end, text.substring(from, text.length() - end));
            return;
        }
        org.apache.xmlbeans.XmlObject look = p.getRuns().stream().filter(r -> r.getCTR().isSetRPr() && !r.text().isBlank()).findFirst().map(r -> r.getCTR().getRPr().copy()).orElse(null);
        while (!p.getRuns().isEmpty()) p.removeRun(0);
        for (Map<String, Object> r : wanted) {
            XWPFRun run = p.createRun();
            if (look != null) look(run, look);
            run.setBold(r.containsKey("b"));
            lines(run, (String) r.get("t"));
        }
    }

    // ---------- "DRAFT - NOT APPROVED" on every page ----------

    private static void markDraft(XWPFDocument document) {
        byte[] sample = new WordFile().write(List.of(), null);
        String mark, line;
        try (XWPFDocument from = new XWPFDocument(new ByteArrayInputStream(sample))) {
            List<XWPFParagraph> top = from.getHeaderList().stream().flatMap(h -> h.getParagraphs().stream()).toList();
            mark = top.stream().map(p -> p.getCTP().xmlText()).filter(x -> x.contains("rotation:315") && x.contains(WordFile.NOT_APPROVED)).findFirst().orElseThrow();
            line = top.stream().filter(p -> p.getText().equals(WordFile.NOT_APPROVED)).map(p -> p.getCTP().xmlText()).findFirst().orElseThrow();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Set<XWPFHeader> headers = Collections.newSetFromMap(new IdentityHashMap<>());
        headers.addAll(document.getHeaderList());
        everyPage(document, headers);
        for (XWPFHeader header : headers) for (String xml : List.of(line, mark)) {
            XWPFParagraph p = header.createParagraph();
            try {
                p.getCTP().set(CTP.Factory.parse(xml));
            } catch (XmlException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** A first page, a left page or a section without a header gets one, or it would have no mark. */
    private static void everyPage(XWPFDocument document, Set<XWPFHeader> headers) {
        CTBody body = document.getDocument().getBody();
        List<CTSectPr> sections = new ArrayList<>();
        for (CTP p : body.getPList()) if (p.isSetPPr() && p.getPPr().isSetSectPr()) sections.add(p.getPPr().getSectPr());
        sections.add(body.isSetSectPr() ? body.getSectPr() : body.addNewSectPr());
        // Some programs write a Word file without the settings part, and the library then fails here.
        boolean settings = document.getRelations().stream().anyMatch(org.apache.poi.xwpf.usermodel.XWPFSettings.class::isInstance);
        boolean evenPages = settings && document.getEvenAndOddHeadings();
        Set<STHdrFtr.Enum> there = new HashSet<>();
        for (CTSectPr section : sections) {
            section.getHeaderReferenceList().forEach(r -> there.add(r.getType()));
            List<STHdrFtr.Enum> needed = new ArrayList<>(List.of(STHdrFtr.DEFAULT));
            if (section.isSetTitlePg()) needed.add(STHdrFtr.FIRST);
            if (evenPages) needed.add(STHdrFtr.EVEN);
            for (STHdrFtr.Enum type : needed) if (there.add(type)) {
                HeaderFooterType kind = type == STHdrFtr.FIRST ? HeaderFooterType.FIRST : type == STHdrFtr.EVEN ? HeaderFooterType.EVEN : HeaderFooterType.DEFAULT;
                headers.add(new org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy(document, section).createHeader(kind == HeaderFooterType.FIRST ? STHdrFtr.FIRST : kind == HeaderFooterType.EVEN ? STHdrFtr.EVEN : STHdrFtr.DEFAULT));
            }
        }
    }

    /** A file that the writer downloaded, changed in Word and uploads again: without the marks of a draft, and with the late fields in their places. */
    static byte[] withoutMarks(byte[] file) {
        return change(file, document -> {
            for (XWPFHeader header : document.getHeaderList()) {
                for (XWPFParagraph p : List.copyOf(header.getParagraphs())) if (p.getCTP().xmlText().contains(WordFile.NOT_APPROVED)) {
                    if (header.getBodyElements().size() == 1) header.createParagraph();
                    header.removeParagraph(p);
                }
            }
            for (XWPFParagraph p : paragraphs(document)) for (Map.Entry<String, String> late : Map.of(NO_SIGNATURE, TemplateFields.SIGNATORY, NO_NUMBER, TemplateFields.NUMBER).entrySet()) {
                int at = text(p).indexOf(late.getKey());
                if (at >= 0) replace(p, at, at + late.getKey().length(), "{{" + late.getValue() + "}}");
            }
        });
    }
}
