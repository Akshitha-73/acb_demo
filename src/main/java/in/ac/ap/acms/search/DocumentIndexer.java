package in.ac.ap.acms.search;

import in.ac.ap.acms.search.PassageSplitter.Page;
import in.ac.ap.acms.search.PassageSplitter.Passage;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Builds the search index in the background, one run at a time. Safe to run again: unchanged documents are skipped.
 * While the AI is off, new documents are stored with their words only, and IndexTimer tries again every minute.
 */
@Service
public class DocumentIndexer {
    static final int DIMENSIONS = 1024;
    private static final Logger log = LoggerFactory.getLogger(DocumentIndexer.class);

    public record Progress(boolean running, int total, int indexed, int unchanged, int failed, int removed,
                           Instant startedAt, Instant finishedAt, String error) {
        static final Progress NEVER_RUN = new Progress(false, 0, 0, 0, 0, 0, null, null, null);
    }

    /** state is ready, waiting or unreadable. reason ends the label code search.state.*, or is null. */
    public record State(UUID id, String state, String reason) {
    }

    /** Documents d with text that are not completely in the index. The parameter is the embedding model. */
    private static final String NOT_READY = """
            exists (select 1 from docs.text_chunks t where t.document_version_id = d.current_version_id and t.text_content ~ '\\S')
              and (not exists (select 1 from docs.search_index_state s where s.document_id = d.document_id and s.status = 'indexed')
                or exists (select 1 from docs.search_passages p where p.document_id = d.document_id
                             and (p.embedding is null or p.document_version_id <> d.current_version_id or p.embedding_model <> ?)))""";

    private record Source(UUID documentId, UUID versionId, UUID caseId, String title, String type) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final AiClient ai;
    private final int passageSize;
    private final int passageOverlap;
    private final PassageSplitter splitter;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "search-index"));
    private final AtomicReference<Progress> progress = new AtomicReference<>(Progress.NEVER_RUN);
    private final AtomicBoolean again = new AtomicBoolean();

    public DocumentIndexer(JdbcTemplate jdbc, TransactionTemplate transaction, AiClient ai,
                           @Value("${acms.search.passage-size}") int passageSize, @Value("${acms.search.passage-overlap}") int passageOverlap) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.ai = ai;
        this.passageSize = passageSize;
        this.passageOverlap = passageOverlap;
        this.splitter = new PassageSplitter(passageSize, passageOverlap);
    }

    public Progress progress() {
        return progress.get();
    }

    /** Returns false if a run is already in progress. */
    public boolean start() {
        Progress before = progress.get();
        if (before.running() || !progress.compareAndSet(before, new Progress(true, 0, 0, 0, 0, 0, Instant.now(), null, null)))
            return false;
        again.set(false);
        worker.submit(this::run);
        return true;
    }

    /** Indexes new text soon. If a run is already in progress, another one follows it. */
    public void request() {
        again.set(true);
        start();
    }

    /** Starts a run if a document is waiting, or if text of a withdrawn one is left. A document that failed is tried again after ten minutes. */
    public void catchUp() {
        if (progress.get().running()) return;
        boolean work = Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from docs.documents d where d.status = 'active' and " + NOT_READY + """
                  and not exists (select 1 from docs.search_index_state s where s.document_id = d.document_id and s.status = 'failed' and s.attempted_at > now() - interval '10 minutes'))
                or exists (select 1 from docs.search_passages p join docs.documents d using (document_id) where d.status <> 'active')""", Boolean.class, ai.embeddingModel()));
        if (work) request();
    }

    /** How far each of these documents is. The caller has checked that the user can open them. */
    List<State> states(Collection<UUID> documents) {
        if (documents.isEmpty()) return List.of();
        boolean aiOff = progress.get().error() != null;
        return jdbc.query("select d.document_id, v.ocr_status, exists (select 1 from docs.text_chunks t where t.document_version_id = d.current_version_id and t.text_content ~ '\\S') has_text, " + NOT_READY + """
                 waiting, exists (select 1 from docs.search_index_state s where s.document_id = d.document_id and s.status = 'failed') failed
                from docs.documents d left join docs.document_versions v on v.document_version_id = d.current_version_id where d.document_id = any(?)""", (rs, i) -> {
            String text = Objects.toString(rs.getString("ocr_status"), "");
            UUID id = rs.getObject(1, UUID.class);
            if (!rs.getBoolean("has_text")) return new State(id, "unreadable", text.equals("none") ? "not_text" : text.equals("failed") ? "failed" : "no_text");
            if (rs.getBoolean("waiting")) return new State(id, "waiting", aiOff ? "ai_off" : rs.getBoolean("failed") ? "again" : null);
            return new State(id, "ready", text.equals("partial") ? "partial" : null);
        }, ai.embeddingModel(), documents.toArray(UUID[]::new));
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    private void run() {
        String error = null;
        try {
            error = checkModel();
            if (!indexAll(error == null)) error = checkModel();
        } catch (Exception e) {
            log.error("Indexing stopped", e);
            error = "Indexing stopped because of an unexpected error. See the application log.";
        }
        String finalError = error;
        progress.updateAndGet(p -> new Progress(false, p.total(), p.indexed(), p.unchanged(), p.failed(), p.removed(), p.startedAt(), Instant.now(), finalError));
        if (again.get()) start();
    }

    /** One small call first, so a stopped Ollama is reported once instead of once per document. */
    private String checkModel() {
        int size;
        try {
            size = ai.embed(List.of("test")).getFirst().length;
        } catch (Exception e) {
            log.warn("Embedding model is not available: {}", e.toString());
            return "The AI service is not available. Start Ollama and check that " + ai.embeddingModel() + " is installed.";
        }
        return size == DIMENSIONS ? null : ai.embeddingModel() + " returns " + size + " numbers per text, but the database column holds " + DIMENSIONS + ".";
    }

    /** Without the AI, only the words of new documents are stored. Returns false if the AI stopped on the way. */
    private boolean indexAll(boolean withAi) {
        boolean stopped = false;
        int removed = jdbc.update("""
                delete from docs.search_index_state s
                where not exists (select 1 from docs.documents d where d.document_id = s.document_id and d.status = 'active')""");
        jdbc.update("""
                delete from docs.search_passages p
                where not exists (select 1 from docs.documents d where d.document_id = p.document_id and d.status = 'active')""");
        List<Source> sources = jdbc.query("""
                        select document_id, current_version_id, case_id, title, document_type from docs.documents
                        where status = 'active' and current_version_id is not null order by created_at desc, document_id""",
                (rs, i) -> new Source(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5)));
        Map<UUID, String> known = new HashMap<>();
        jdbc.query("select document_id, fingerprint from docs.search_index_state where status = 'indexed'",
                rs -> {
                    known.put(rs.getObject(1, UUID.class), rs.getString(2));
                });
        progress.updateAndGet(p -> new Progress(true, sources.size(), 0, 0, 0, removed, p.startedAt(), null, null));
        for (Source source : sources) {
            if (Thread.currentThread().isInterrupted()) return true;
            int indexed = 0, unchanged = 0, failed = 0;
            try {
                if (!withAi || stopped) keepWords(source);
                else if (index(source, known.get(source.documentId()))) indexed = 1;
                else unchanged = 1;
            } catch (Exception e) {
                if (withAi && !stopped && checkModel() != null) stopped = true;
                else {
                    failed = 1;
                    log.warn("Could not index document {}", source.documentId(), e);
                    recordFailure(source, e);
                }
                try {
                    keepWords(source);
                } catch (Exception again) {
                    log.warn("Could not store the words of document {}", source.documentId(), again);
                }
            }
            int i = indexed, u = unchanged, f = failed;
            progress.updateAndGet(p -> new Progress(true, p.total(), p.indexed() + i, p.unchanged() + u, p.failed() + f, p.removed(), p.startedAt(), null, null));
        }
        return !stopped;
    }

    private boolean index(Source source, String knownFingerprint) {
        List<Page> pages = pages(source);
        String fingerprint = fingerprint(source, pages);
        if (fingerprint.equals(knownFingerprint)) return false;

        List<Passage> passages = splitter.split(pages);
        List<float[]> vectors = passages.isEmpty() ? List.of()
                : ai.embed(passages.stream().map(p -> source.title() + "\n" + p.text()).toList());
        if (vectors.size() != passages.size()) throw new IllegalStateException("The model returned " + vectors.size() + " vectors for " + passages.size() + " passages");

        transaction.executeWithoutResult(status -> {
            if (!store(source, passages, vectors)) return;
            jdbc.update("""
                    insert into docs.search_index_state(document_id, fingerprint, status, passage_count, indexed_at) values (?, ?, 'indexed', ?, now())
                    on conflict (document_id) do update set fingerprint = excluded.fingerprint, status = 'indexed', passage_count = excluded.passage_count,
                        error = null, attempted_at = now(), indexed_at = now()""", source.documentId(), fingerprint, passages.size());
        });
        return true;
    }

    private List<Page> pages(Source source) {
        return jdbc.query("select page_from, text_content from docs.text_chunks where document_version_id = ? order by chunk_no",
                (rs, i) -> new Page(rs.getObject(1, Integer.class), rs.getString(2)), source.versionId());
    }

    /** For a document that has nothing in the index yet. */
    private void keepWords(Source source) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from docs.search_passages where document_version_id = ?)", Boolean.class, source.versionId()))) return;
        List<Passage> passages = splitter.split(pages(source));
        transaction.executeWithoutResult(status -> store(source, passages, null));
    }

    /** Returns false if the document was withdrawn or replaced in the meantime. It stays locked until the passages are stored, so a withdrawal removes them. */
    private boolean store(Source source, List<Passage> passages, List<float[]> vectors) {
        if (jdbc.queryForList("select 1 from docs.documents where document_id = ? and status = 'active' and current_version_id = ? for share", source.documentId(), source.versionId()).isEmpty()) return false;
        jdbc.update("delete from docs.search_passages where document_id = ?", source.documentId());
        for (int i = 0; i < passages.size(); i++) {
            Passage p = passages.get(i);
            jdbc.update("""
                            insert into docs.search_passages(document_id, document_version_id, case_id, title, passage_no, page_from, page_to,
                                                             char_start, char_end, content, similar_key, embedding_model, embedding)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::vector)""",
                    source.documentId(), source.versionId(), source.caseId(), source.title(), p.number(), p.pageFrom(), p.pageTo(),
                    p.start(), p.end(), p.text(), similarKey(p.text()), ai.embeddingModel(), vectors == null ? null : Arrays.toString(vectors.get(i)));
        }
        return true;
    }

    /** Earlier passages stay searchable. The next run tries this document again. */
    private void recordFailure(Source source, Exception e) {
        try {
            jdbc.update("""
                    insert into docs.search_index_state(document_id, status, error) values (?, 'failed', ?)
                    on conflict (document_id) do update set status = 'failed', error = excluded.error, attempted_at = now()""",
                    source.documentId(), e.getClass().getSimpleName());
        } catch (Exception alsoFailed) {
            log.warn("Could not record the failure for document {}", source.documentId(), alsoFailed);
        }
    }

    /** Changes when the text, title, embedding model or passage settings change. Raise the version when the splitting code changes. */
    private String fingerprint(Source source, List<Page> pages) {
        StringBuilder all = new StringBuilder("v2|" + ai.embeddingModel() + "|" + passageSize + "|" + passageOverlap + "|" + source.versionId() + "|" + source.caseId() + "|" + source.title());
        for (Page page : pages) all.append("\u0000").append(page.number()).append("\u0000").append(page.text());
        return sha256(all.toString());
    }

    static String similarKey(String text) {
        return sha256(text.toLowerCase(Locale.ROOT).replaceAll("[\\p{Nd}\\p{P}\\p{S}\\s]+", " ").trim());
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
